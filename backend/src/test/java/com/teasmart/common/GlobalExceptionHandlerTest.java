package com.teasmart.common;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpMethod;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.unit.DataSize;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class GlobalExceptionHandlerTest {

    private GlobalExceptionHandler handler;

    @BeforeEach
    void setUp() {
        handler = new GlobalExceptionHandler();
        ReflectionTestUtils.setField(handler, "maxFileSize", DataSize.ofMegabytes(5));
    }

    @Test
    @DisplayName("MaxUploadSizeExceededException(-1) 回退到配置的 5MB 而非 0KB")
    void handleMaxUploadFallsBackToConfiguredLimit() {
        Result<Void> result = handler.handleMaxUpload(new MaxUploadSizeExceededException(-1));

        assertThat(result.getCode()).isEqualTo(400);
        assertThat(result.getMessage()).isEqualTo("文件大小不能超过5MB");
    }

    @Test
    @DisplayName("MaxUploadSizeExceededException 携带具体上限时按 MB 展示")
    void handleMaxUploadUsesExplicitLimit() {
        Result<Void> result = handler.handleMaxUpload(new MaxUploadSizeExceededException(2L * 1024 * 1024));

        assertThat(result.getCode()).isEqualTo(400);
        assertThat(result.getMessage()).isEqualTo("文件大小不能超过2MB");
    }

    @Test
    @DisplayName("NoResourceFoundException 返回 404 接口不存在")
    void handleNoResourceFoundReturns404() {
        Result<Void> result = handler.handleNotFound(new NoResourceFoundException(HttpMethod.GET, "/api/unknown"));

        assertThat(result.getCode()).isEqualTo(404);
        assertThat(result.getMessage()).isEqualTo("接口不存在");
    }

    @Test
    @DisplayName("MethodArgumentTypeMismatchException 返回 400 参数类型错误")
    void handleTypeMismatchReturns400() {
        MethodArgumentTypeMismatchException ex = mock(MethodArgumentTypeMismatchException.class);
        Result<Void> result = handler.handleTypeMismatch(ex);

        assertThat(result.getCode()).isEqualTo(400);
        assertThat(result.getMessage()).isEqualTo("参数类型错误");
    }

    @Test
    @DisplayName("请求体格式错误、缺参、不支持方法与唯一键冲突返回精确状态码")
    void handleCommonHttpAndDbExceptions() {
        assertThat(handler.handleMessageNotReadable(mock(HttpMessageNotReadableException.class)).getCode())
                .isEqualTo(400);
        assertThat(handler.handleMissingParam(new MissingServletRequestParameterException("id", "Long")).getCode())
                .isEqualTo(400);
        assertThat(handler.handleMethodNotSupported(new HttpRequestMethodNotSupportedException("PATCH")).getCode())
                .isEqualTo(405);
        assertThat(handler.handleDuplicateKey(new DuplicateKeyException("dup")).getCode())
                .isEqualTo(409);
    }
}
