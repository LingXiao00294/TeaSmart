package com.teasmart.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teasmart.config.AiConfig;
import com.teasmart.entity.Product;
import com.teasmart.mapper.ProductMapper;
import com.teasmart.vo.RecommendVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AiServiceTest {

    @Test
    @DisplayName("AiConfig 默认指向 DeepSeek API，忽略空白覆盖并规范化末尾斜杠")
    void aiConfigDefaultsToDeepSeekAndNormalizesBaseUrl() {
        AiConfig config = new AiConfig();
        assertThat(config.getBaseUrl()).isEqualTo("https://api.deepseek.com");
        assertThat(config.getModel()).isEqualTo("deepseek-chat");
        assertThat(config.getMaxTokens()).isEqualTo(1000);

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
        assertThat(config.getModel()).isEqualTo("deepseek-chat");
        assertThat(config.getMaxTokens()).isEqualTo(1000);

        config.setBaseUrl(" https://api.deepseek.com/v1/// ");
        assertThat(config.getBaseUrl()).isEqualTo("https://api.deepseek.com/v1");
        assertThat(config.getBaseUrl() + "/chat/completions")
                .isEqualTo("https://api.deepseek.com/v1/chat/completions");
    }

    @Test
    @DisplayName("parseRecommendResponse 支持无反引号自然语言包裹的 JSON 数组并按 productId 去重")
    void parseRecommendResponseHandlesProseWrappedJsonAndDeduplicates() {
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
                  "choices": [
                    {
                      "message": {
                        "content": "好的，为您精选以下饮品：[{\\"productId\\": 1, \\"reason\\": \\"经典必点\\"}, {\\"productId\\": 1, \\"reason\\": \\"重复项应去重\\"}, {\\"reason\\": \\"缺少productId应忽略\\"}, {\\"productId\\": 999, \\"reason\\": \\"不存在\\"}, {\\"productId\\": 6, \\"reason\\": \\"椰香丝滑\\"}] 祝您用餐愉快！"
                      }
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
}
