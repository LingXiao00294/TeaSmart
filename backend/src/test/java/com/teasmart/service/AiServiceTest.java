package com.teasmart.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teasmart.config.AiConfig;
import com.teasmart.entity.Product;
import com.teasmart.mapper.ProductMapper;
import com.teasmart.vo.RecommendVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AiServiceTest {

    @Test
    @DisplayName("AiConfig 默认使用 DeepSeek Responses API 与 deepseek-flash，仅允许受支持模型并规范化 URL")
    void aiConfigDefaultsAndRestrictsSupportedModels() {
        AiConfig config = new AiConfig();
        assertThat(config.getBaseUrl()).isEqualTo("https://api.deepseek.com");
        assertThat(config.getModel()).isEqualTo("deepseek-flash");
        assertThat(config.getMaxTokens()).isEqualTo(2000);
        assertThat(AiConfig.SUPPORTED_MODELS).containsExactlyInAnyOrder("deepseek-flash", "deepseek-v4-pro");

        // 空白覆盖保留当前/默认配置
        config.setBaseUrl("");
        config.setBaseUrl("   ");
        config.setBaseUrl(null);
        config.setBaseUrl("///");
        config.setModel("");
        config.setModel("   ");
        config.setModel(null);
        config.setMaxTokens(0);
        config.setMaxTokens(-100);

        assertThat(config.getBaseUrl()).isEqualTo("https://api.deepseek.com");
        assertThat(config.getModel()).isEqualTo("deepseek-flash");
        assertThat(config.getMaxTokens()).isEqualTo(2000);

        // 受支持模型正常切换
        config.setModel(" deepseek-v4-pro ");
        assertThat(config.getModel()).isEqualTo("deepseek-v4-pro");
        config.setModel("deepseek-flash");
        assertThat(config.getModel()).isEqualTo("deepseek-flash");

        // 未受支持模型回退为默认 deepseek-flash
        config.setModel("deepseek-v4-pro");
        config.setModel("deepseek-chat");
        assertThat(config.getModel()).isEqualTo("deepseek-flash");
        config.setModel("qwen-turbo");
        assertThat(config.getModel()).isEqualTo("deepseek-flash");
        config.setModel("gpt-4o");
        assertThat(config.getModel()).isEqualTo("deepseek-flash");

        // 规范化末尾斜杠
        config.setBaseUrl(" https://api.deepseek.com/v1/// ");
        assertThat(config.getBaseUrl()).isEqualTo("https://api.deepseek.com/v1");
        assertThat(config.getBaseUrl() + "/responses")
                .isEqualTo("https://api.deepseek.com/v1/responses");
    }

    @Test
    @DisplayName("parseRecommendResponse 解析 Responses API output 数组并支持自然语言包裹与 productId 去重")
    void parseRecommendResponseHandlesResponsesApiOutputAndDeduplicates() {
        AiService service = new AiService(
                new AiConfig(),
                mock(ProductMapper.class),
                mock(KnowledgeService.class),
                new ObjectMapper());

        Product p1 = new Product();
        p1.setId(1L);
        p1.setName("珍珠奶茶");
        p1.setPrice(new BigDecimal("8.00"));

        Product p2 = new Product();
        p2.setId(6L);
        p2.setName("生椰拿铁");
        p2.setPrice(new BigDecimal("11.00"));

        String rawResponse = """
                {
                  "object": "response",
                  "status": "completed",
                  "output": [
                    {
                      "type": "reasoning",
                      "summary": [{"type": "summary_text", "text": "正在分析菜单..."}]
                    },
                    {
                      "type": "message",
                      "role": "assistant",
                      "content": [
                        {
                          "type": "output_text",
                          "text": "好的，为您精选以下饮品：[{\\"productId\\": 1, \\"reason\\": \\"经典必点\\"}, {\\"productId\\": 1, \\"reason\\": \\"重复项应去重\\"}, {\\"reason\\": \\"缺少productId应忽略\\"}, {\\"productId\\": 999, \\"reason\\": \\"不存在\\"}, {\\"productId\\": 6, \\"reason\\": \\"椰香丝滑\\"}] 祝您用餐愉快！"
                        }
                      ]
                    }
                  ]
                }
                """;

        List<RecommendVO> result = service.parseRecommendResponse(rawResponse, List.of(p1, p2));

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getProductId()).isEqualTo(1L);
        assertThat(result.get(0).getName()).isEqualTo("珍珠奶茶");
        assertThat(result.get(0).getReason()).isEqualTo("经典必点");
        assertThat(result.get(1).getProductId()).isEqualTo(6L);
        assertThat(result.get(1).getName()).isEqualTo("生椰拿铁");
        assertThat(result.get(1).getReason()).isEqualTo("椰香丝滑");

        service.shutdown();
    }

    @Test
    @DisplayName("consumeResponsesStream 仅转发 output_text.delta、忽略推理与生命周期事件并在 response.completed 处结束")
    void consumeResponsesStreamForwardsOutputTextAndStopsOnCompleted() throws Exception {
        AiService service = new AiService(
                new AiConfig(),
                mock(ProductMapper.class),
                mock(KnowledgeService.class),
                new ObjectMapper());

        String ssePayload = String.join("\r\n",
                "event: response.created",
                "data: {\"type\":\"response.created\",\"response\":{\"id\":\"resp_1\"}}",
                "",
                "event: response.reasoning_text.delta",
                "data: {\"type\":\"response.reasoning_text.delta\",\"delta\":\"内部推理过程\"}",
                "",
                "event: response.output_text.delta",
                "data: {\"type\":\"response.output_text.delta\",\"delta\":\"推荐\"}",
                "",
                "event: response.output_text.delta",
                "data:{\"type\":\"response.output_text.delta\",\"delta\":\"生椰拿铁\"}",
                "",
                "event: response.output_text.done",
                "data: {\"type\":\"response.output_text.done\",\"text\":\"推荐生椰拿铁\"}",
                "",
                "event: response.completed",
                "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}",
                "",
                "event: response.output_text.delta",
                "data: {\"type\":\"response.output_text.delta\",\"delta\":\"不应继续读取\"}"
        );

        SseEmitter emitter = mock(SseEmitter.class);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        AiService.StreamResult res = service.consumeResponsesStream(
                new BufferedReader(new StringReader(ssePayload)),
                emitter,
                cancelled,
                () -> {});

        assertThat(res.dataSent).isTrue();
        assertThat(res.errorSent).isFalse();
        assertThat(cancelled.get()).isFalse();
        // 仅转发 2 条 response.output_text.delta，不包含 reasoning 或 response.completed 之后的数据
        verify(emitter, times(2)).send(any(SseEmitter.SseEventBuilder.class));
        verify(emitter, never()).complete();

        service.shutdown();
    }

    @Test
    @DisplayName("consumeResponsesStream 遇到 response.failed 或 error 事件时下发 SSE error 并结束")
    void consumeResponsesStreamHandlesFailedAndErrorEvents() throws Exception {
        AiService service = new AiService(
                new AiConfig(),
                mock(ProductMapper.class),
                mock(KnowledgeService.class),
                new ObjectMapper());

        String failedPayload = String.join("\n",
                "event: response.failed",
                "data: {\"type\":\"response.failed\",\"response\":{\"error\":{\"message\":\"quota exceeded\"}}}",
                ""
        );

        SseEmitter emitter = mock(SseEmitter.class);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        AiService.StreamResult res = service.consumeResponsesStream(
                new BufferedReader(new StringReader(failedPayload)),
                emitter,
                cancelled,
                () -> {});

        assertThat(res.dataSent).isFalse();
        assertThat(res.errorSent).isTrue();
        // error event + [DONE]
        verify(emitter, times(2)).send(any(SseEmitter.SseEventBuilder.class));
        verify(emitter).complete();

        service.shutdown();
    }

    @ParameterizedTest
    @ValueSource(strings = {"response.failed", "error", "response.incomplete", "EOF", "[DONE]"})
    void partialResponseWithoutCompletionReportsError(String terminal) throws Exception {
        AiService service = new AiService(new AiConfig(), mock(ProductMapper.class),
                mock(KnowledgeService.class), new ObjectMapper());
        String stream = "data: {\"type\":\"response.output_text.delta\",\"delta\":\"部分文字\"}\n\n"
                + switch (terminal) {
                    case "EOF" -> "";
                    case "[DONE]" -> "data: [DONE]\n\n";
                    default -> "data: {\"type\":\"" + terminal + "\"}\n\n";
                };
        SseEmitter emitter = mock(SseEmitter.class);
        AiService.StreamResult result = service.consumeResponsesStream(
                new BufferedReader(new StringReader(stream)), emitter, new AtomicBoolean(), () -> {});
        assertThat(result.dataSent).isTrue();
        assertThat(result.errorSent).isTrue();
        verify(emitter, times(3)).send(any(SseEmitter.SseEventBuilder.class));
        verify(emitter).complete();
        service.shutdown();
    }

    @Test
    @DisplayName("consumeResponsesStream 在客户端断连抛出 IOException 时立即取消上游流")
    void consumeResponsesStreamCancelsUpstreamOnClientDisconnect() throws Exception {
        AiService service = new AiService(
                new AiConfig(),
                mock(ProductMapper.class),
                mock(KnowledgeService.class),
                new ObjectMapper());

        String ssePayload = String.join("\n",
                "event: response.output_text.delta",
                "data: {\"type\":\"response.output_text.delta\",\"delta\":\"第一段\"}",
                "",
                "event: response.output_text.delta",
                "data: {\"type\":\"response.output_text.delta\",\"delta\":\"第二段\"}",
                ""
        );

        SseEmitter emitter = mock(SseEmitter.class);
        doThrow(new IOException("Broken pipe")).when(emitter).send(any(SseEmitter.SseEventBuilder.class));

        AtomicBoolean cancelled = new AtomicBoolean(false);
        AtomicBoolean upstreamCancelled = new AtomicBoolean(false);

        service.consumeResponsesStream(
                new BufferedReader(new StringReader(ssePayload)),
                emitter,
                cancelled,
                () -> upstreamCancelled.set(true));

        assertThat(cancelled.get()).isTrue();
        assertThat(upstreamCancelled.get()).isTrue();
        verify(emitter, times(1)).send(any(SseEmitter.SseEventBuilder.class));

        service.shutdown();
    }
}
