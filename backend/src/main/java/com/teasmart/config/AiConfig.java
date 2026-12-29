package com.teasmart.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.Set;

@Configuration
@ConfigurationProperties(prefix = "ai")
public class AiConfig {

    private static final Logger log = LoggerFactory.getLogger(AiConfig.class);

    public static final String DEFAULT_BASE_URL = "https://api.deepseek.com";
    public static final String DEFAULT_MODEL = "deepseek-flash";
    public static final Set<String> SUPPORTED_MODELS = Set.of("deepseek-flash", "deepseek-v4-pro");

    private String apiKey = "";
    private String baseUrl = DEFAULT_BASE_URL;
    private String model = DEFAULT_MODEL;
    private int maxTokens = 2000;

    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }

    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) {
        if (baseUrl != null && !baseUrl.isBlank()) {
            String normalized = baseUrl.trim();
            while (normalized.endsWith("/")) {
                normalized = normalized.substring(0, normalized.length() - 1);
            }
            if (!normalized.isEmpty()) {
                this.baseUrl = normalized;
            }
        }
    }

    public String getModel() { return model; }
    public void setModel(String model) {
        if (model == null || model.isBlank()) {
            return;
        }
        String normalized = model.trim();
        if (SUPPORTED_MODELS.contains(normalized)) {
            this.model = normalized;
        } else {
            log.warn("不支持的 DeepSeek 模型 '{}'，仅支持 {}，已回退为 {}",
                    normalized, SUPPORTED_MODELS, DEFAULT_MODEL);
            this.model = DEFAULT_MODEL;
        }
    }

    public int getMaxTokens() { return maxTokens; }
    public void setMaxTokens(int maxTokens) {
        if (maxTokens > 0) {
            this.maxTokens = maxTokens;
        }
    }

    public boolean isAvailable() {
        return apiKey != null && !apiKey.isBlank();
    }
}
