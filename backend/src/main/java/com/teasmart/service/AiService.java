package com.teasmart.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.teasmart.config.AiConfig;
import com.teasmart.dto.ChatRequest;
import com.teasmart.entity.Product;
import com.teasmart.mapper.ProductMapper;
import com.teasmart.vo.RecommendVO;
import jakarta.annotation.PreDestroy;
import okhttp3.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

@Service
public class AiService {

    private static final Logger log = LoggerFactory.getLogger(AiService.class);
    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");
    /** 多轮对话最多携带的历史消息条数，超出按最近截断，避免 token 超限 */
    private static final int MAX_HISTORY = 10;
    /** 单条历史消息最大字符数 */
    private static final int MAX_HISTORY_CONTENT_LENGTH = 2000;

    private final AiConfig aiConfig;
    private final ProductMapper productMapper;
    private final KnowledgeService knowledgeService;
    private final ObjectMapper objectMapper;
    private final OkHttpClient httpClient;
    private final ThreadPoolExecutor chatExecutor;

    public AiService(AiConfig aiConfig, ProductMapper productMapper,
                     KnowledgeService knowledgeService, ObjectMapper objectMapper) {
        this.aiConfig = aiConfig;
        this.productMapper = productMapper;
        this.knowledgeService = knowledgeService;
        this.objectMapper = objectMapper;
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build();
        AtomicInteger threadIndex = new AtomicInteger(1);
        this.chatExecutor = new ThreadPoolExecutor(
                4,
                16,
                60L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(32),
                r -> {
                    Thread t = new Thread(r, "ai-chat-stream-" + threadIndex.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy()
        );
    }

    @PreDestroy
    public void shutdown() {
        chatExecutor.shutdownNow();
    }

    public List<RecommendVO> recommend() {
        List<Product> products = productMapper.selectList(
                new LambdaQueryWrapper<Product>()
                        .eq(Product::getStatus, 1)
                        .eq(Product::getDeleted, 0));

        if (!aiConfig.isAvailable()) {
            return mockRecommend(products);
        }

        try {
            String productList = products.stream()
                    .map(p -> p.getId() + ". " + p.getName() + "（" + p.getDescription() + "，¥" + p.getPrice() + "）")
                    .collect(Collectors.joining("\n"));

            String prompt = "你是茶小智饮品店的推荐助手。以下是我们的菜单：\n" + productList
                    + "\n\n请从以上商品中推荐3款，只返回严格JSON数组，不要包含任何其他文字或Markdown。"
                    + "格式：[{\"productId\":数字,\"reason\":\"推荐理由\"}]"
                    + "\n注意：productId必须是上面列表中存在的数字，不要编造。";

            String knowledge = knowledgeService.buildKnowledgeContext();
            String systemPrompt = "你是茶小智饮品推荐助手。" + knowledge;

            Map<String, Object> bodyMap = new HashMap<>();
            bodyMap.put("model", aiConfig.getModel());
            bodyMap.put("instructions", systemPrompt);
            bodyMap.put("input", prompt);
            bodyMap.put("max_output_tokens", aiConfig.getMaxTokens());

            Request request = new Request.Builder()
                    .url(aiConfig.getBaseUrl() + "/responses")
                    .addHeader("Authorization", "Bearer " + aiConfig.getApiKey())
                    .post(RequestBody.create(objectMapper.writeValueAsString(bodyMap), JSON_MEDIA))
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    log.warn("AI推荐API返回: {}", response.code());
                    return mockRecommend(products);
                }
                String responseBody = response.body().string();
                if (responseBody.isBlank()) {
                    log.warn("AI推荐API返回空响应");
                    return mockRecommend(products);
                }
                return parseRecommendResponse(responseBody, products);
            }
        } catch (Exception e) {
            log.warn("AI推荐失败，使用mock数据: {}", e.getMessage());
            return mockRecommend(products);
        }
    }

    public SseEmitter chat(String message, List<ChatRequest.ChatMessage> history) {
        SseEmitter emitter = new SseEmitter(60000L);

        if (!aiConfig.isAvailable()) {
            sendSseErrorAndComplete(emitter, "AI 功能暂未配置 API Key，无法使用聊天功能。");
            return emitter;
        }

        // cancelled 标志消除客户端提前断连与 Call 创建之间的竞态
        AtomicBoolean cancelled = new AtomicBoolean(false);
        AtomicReference<Call> callRef = new AtomicReference<>();
        Runnable cancelCall = () -> {
            cancelled.set(true);
            Call c = callRef.get();
            if (c != null) {
                c.cancel();
            }
        };
        emitter.onCompletion(cancelCall);
        emitter.onTimeout(cancelCall);
        emitter.onError(e -> cancelCall.run());

        try {
            chatExecutor.execute(() -> streamChat(emitter, message, history, cancelled, callRef));
        } catch (RejectedExecutionException e) {
            log.warn("AI 聊天线程池已满，拒绝新请求");
            sendSseErrorAndComplete(emitter, "当前咨询人数较多，请稍后再试");
        }

        return emitter;
    }

    private void streamChat(SseEmitter emitter,
                            String message,
                            List<ChatRequest.ChatMessage> history,
                            AtomicBoolean cancelled,
                            AtomicReference<Call> callRef) {
        if (cancelled.get()) {
            return;
        }

        boolean dataSent = false;
        try {
            String knowledge = knowledgeService.buildKnowledgeContext();
            if (cancelled.get()) {
                return;
            }

            String chatSystemPrompt = "你是茶小智饮品店的智能点单助手。你可以推荐饮品、回答关于饮品的问题、介绍口味特点。回答要简洁友好，控制在200字以内。" + knowledge;

            List<Map<String, String>> input = new ArrayList<>();
            // 追加历史多轮：仅接受 user/assistant，过滤空内容与 null 元素；按最近 MAX_HISTORY 条截断并限制单条长度
            if (history != null) {
                int from = Math.max(0, history.size() - MAX_HISTORY);
                for (int i = from; i < history.size(); i++) {
                    ChatRequest.ChatMessage m = history.get(i);
                    if (m == null) continue;
                    String role = m.getRole();
                    String content = m.getContent();
                    if (content == null || content.isBlank()) continue;
                    if (!"user".equals(role) && !"assistant".equals(role)) continue;
                    if (content.length() > MAX_HISTORY_CONTENT_LENGTH) {
                        content = content.substring(0, MAX_HISTORY_CONTENT_LENGTH);
                    }
                    input.add(Map.of("role", role, "content", content));
                }
            }
            input.add(Map.of("role", "user", "content", message));

            Map<String, Object> bodyMap = new HashMap<>();
            bodyMap.put("model", aiConfig.getModel());
            bodyMap.put("instructions", chatSystemPrompt);
            bodyMap.put("input", input);
            bodyMap.put("max_output_tokens", aiConfig.getMaxTokens());
            bodyMap.put("stream", true);

            Request request = new Request.Builder()
                    .url(aiConfig.getBaseUrl() + "/responses")
                    .addHeader("Authorization", "Bearer " + aiConfig.getApiKey())
                    .post(RequestBody.create(objectMapper.writeValueAsString(bodyMap), JSON_MEDIA))
                    .build();

            Call call = httpClient.newCall(request);
            callRef.set(call);
            if (cancelled.get()) {
                call.cancel();
                return;
            }

            try (Response response = call.execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    if (!cancelled.get()) {
                        sendSseErrorAndComplete(emitter, "AI 服务返回错误: " + response.code());
                    }
                    return;
                }

                try (var reader = new BufferedReader(
                        new InputStreamReader(response.body().byteStream(), StandardCharsets.UTF_8))) {
                    StreamResult streamResult = consumeResponsesStream(reader, emitter, cancelled, call::cancel);
                    dataSent = streamResult.dataSent;
                    if (streamResult.errorSent || cancelled.get()) {
                        return;
                    }
                }
            }

            if (!cancelled.get()) {
                emitter.send(SseEmitter.event().data("[DONE]"));
                emitter.complete();
            }
        } catch (Exception e) {
            if (cancelled.get()) {
                log.debug("AI 聊天流因客户端取消而结束: {}", e.getMessage());
                return;
            }
            log.warn("AI聊天失败: {}", e.getMessage());
            if (!dataSent) {
                sendSseErrorAndComplete(emitter, "抱歉，AI 服务暂时不可用。");
            } else {
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                }
            }
        }
    }

    static final class StreamResult {
        boolean dataSent;
        boolean errorSent;
    }

    StreamResult consumeResponsesStream(BufferedReader reader,
                                        SseEmitter emitter,
                                        AtomicBoolean cancelled,
                                        Runnable cancelUpstream) throws IOException {
        StreamResult result = new StreamResult();
        String currentEvent = "";
        String line;
        while (!cancelled.get() && (line = reader.readLine()) != null) {
            if (line.endsWith("\r")) {
                line = line.substring(0, line.length() - 1);
            }
            if (line.isEmpty()) {
                currentEvent = "";
                continue;
            }
            if (line.startsWith("event:")) {
                String ev = line.substring(6);
                if (ev.startsWith(" ")) {
                    ev = ev.substring(1);
                }
                currentEvent = ev.trim();
                continue;
            }
            if (!line.startsWith("data:")) {
                continue;
            }
            String data = line.substring(5);
            if (data.startsWith(" ")) {
                data = data.substring(1);
            }
            data = data.trim();
            if (data.isEmpty()) {
                continue;
            }
            if ("[DONE]".equals(data)) {
                break;
            }

            JsonNode root;
            try {
                root = objectMapper.readTree(data);
            } catch (JsonProcessingException parseEx) {
                log.debug("忽略无法解析的 AI SSE 分片: {}", parseEx.getMessage());
                continue;
            }

            String eventType = root.path("type").asText("");
            if (eventType.isBlank()) {
                eventType = currentEvent;
            }

            if ("response.output_text.delta".equals(eventType)) {
                String delta = root.path("delta").asText("");
                if (!delta.isEmpty()) {
                    try {
                        emitter.send(SseEmitter.event().data(delta));
                        result.dataSent = true;
                    } catch (IOException sendEx) {
                        // 客户端断连时立即取消上游请求并退出读取循环
                        cancelled.set(true);
                        if (cancelUpstream != null) {
                            cancelUpstream.run();
                        }
                        log.debug("SSE 客户端已断开连接，终止上游 AI 流: {}", sendEx.getMessage());
                        return result;
                    }
                }
            } else if ("response.completed".equals(eventType) || "response.incomplete".equals(eventType)) {
                break;
            } else if ("response.failed".equals(eventType) || "error".equals(eventType)) {
                String errMsg = extractErrorMessage(root);
                log.warn("DeepSeek Responses 流式返回错误事件 ({}): {}", eventType, errMsg);
                if (!result.dataSent && !cancelled.get()) {
                    sendSseErrorAndComplete(emitter, "AI 服务返回错误: " + errMsg);
                    result.errorSent = true;
                    return result;
                }
                break;
            }
            // 忽略 response.reasoning_text.delta 及其他生命周期事件
        }
        return result;
    }

    private String extractErrorMessage(JsonNode root) {
        String msg = root.path("response").path("error").path("message").asText("");
        if (!msg.isBlank()) return msg;
        msg = root.path("error").path("message").asText("");
        if (!msg.isBlank()) return msg;
        msg = root.path("message").asText("");
        if (!msg.isBlank()) return msg;
        return "未知错误";
    }

    private String extractOutputText(JsonNode root) {
        StringBuilder sb = new StringBuilder();
        JsonNode output = root.path("output");
        if (output.isArray()) {
            for (JsonNode item : output) {
                if (!"message".equals(item.path("type").asText())) {
                    continue;
                }
                JsonNode content = item.path("content");
                if (content.isArray()) {
                    for (JsonNode part : content) {
                        if ("output_text".equals(part.path("type").asText())) {
                            sb.append(part.path("text").asText(""));
                        }
                    }
                }
            }
        }
        String extracted = sb.toString();
        if (!extracted.isBlank()) {
            return extracted;
        }
        return root.path("output_text").asText("");
    }

    private void sendSseErrorAndComplete(SseEmitter emitter, String message) {
        try {
            emitter.send(SseEmitter.event().name("error").data(message));
            emitter.send(SseEmitter.event().data("[DONE]"));
            emitter.complete();
        } catch (Exception e) {
            emitter.completeWithError(e);
        }
    }

    List<RecommendVO> parseRecommendResponse(String response, List<Product> products) {
        try {
            JsonNode root = objectMapper.readTree(response);
            String content = extractOutputText(root);

            if (content.isBlank()) {
                log.warn("AI推荐output_text为空，可能是推理模型token不足");
                return mockRecommend(products);
            }

            String json = content.trim();
            int start = json.indexOf('[');
            int end = json.lastIndexOf(']');
            if (start >= 0 && end > start) {
                json = json.substring(start, end + 1);
            }

            List<Map<String, Object>> items = objectMapper.readValue(json, new TypeReference<>() {});
            Map<Long, Product> productMap = products.stream()
                    .collect(Collectors.toMap(Product::getId, p -> p, (a, b) -> a));

            List<RecommendVO> result = new ArrayList<>();
            Set<Long> seen = new HashSet<>();
            for (Map<String, Object> item : items) {
                if (item == null || item.get("productId") == null) {
                    continue;
                }
                Long pid = Long.valueOf(item.get("productId").toString());
                if (productMap.containsKey(pid) && seen.add(pid)) {
                    Product p = productMap.get(pid);
                    RecommendVO vo = new RecommendVO();
                    vo.setProductId(pid);
                    vo.setName(p.getName());
                    Object reasonObj = item.get("reason");
                    vo.setReason(reasonObj != null && !reasonObj.toString().isBlank()
                            ? reasonObj.toString()
                            : "推荐品尝");
                    result.add(vo);
                }
            }

            if (!result.isEmpty()) return result;
        } catch (Exception e) {
            log.warn("解析AI推荐响应失败: {}", e.getMessage());
        }

        return mockRecommend(products);
    }

    private List<RecommendVO> mockRecommend(List<Product> products) {
        List<String> reasons = List.of("人气爆款，口感醇厚，不容错过", "清爽解腻，夏日必备", "经典口味，好评如潮");
        return products.stream().limit(3).map(p -> {
            RecommendVO vo = new RecommendVO();
            vo.setProductId(p.getId());
            vo.setName(p.getName());
            int idx = products.indexOf(p);
            vo.setReason(reasons.get(idx % reasons.size()));
            return vo;
        }).collect(Collectors.toList());
    }
}
