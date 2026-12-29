package com.teasmart.service;

import com.teasmart.common.BusinessException;
import com.teasmart.mapper.BannerMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class BannerServiceTest {

    @Test
    @DisplayName("null 输入返回空串")
    void urlPrefixNullReturnsEmpty() {
        assertThat(BannerService.urlPrefix(null)).isEmpty();
    }

    @Test
    @DisplayName("空串和纯空白返回空串")
    void urlPrefixBlankReturnsEmpty() {
        assertThat(BannerService.urlPrefix("")).isEmpty();
        assertThat(BannerService.urlPrefix("   ")).isEmpty();
    }

    @Test
    @DisplayName("标准的 /teasmart 原样返回")
    void urlPrefixStandardSlash() {
        assertThat(BannerService.urlPrefix("/teasmart")).isEqualTo("/teasmart");
    }

    @Test
    @DisplayName("缺少前导斜杠自动补")
    void urlPrefixAddsLeadingSlash() {
        assertThat(BannerService.urlPrefix("teasmart")).isEqualTo("/teasmart");
    }

    @Test
    @DisplayName("末尾斜杠被去掉")
    void urlPrefixStripsTrailingSlash() {
        assertThat(BannerService.urlPrefix("/teasmart/")).isEqualTo("/teasmart");
        assertThat(BannerService.urlPrefix("teasmart/")).isEqualTo("/teasmart");
    }

    @Test
    @DisplayName("多段路径保留中间斜杠")
    void urlPrefixMultiSegment() {
        assertThat(BannerService.urlPrefix("/a/b")).isEqualTo("/a/b");
        assertThat(BannerService.urlPrefix("/a/b/")).isEqualTo("/a/b");
    }

    @Test
    @DisplayName("拼接出来的上传 URL 形如 <prefix>/uploads/<date>/<file>")
    void uploadUrlShape() {
        String url = BannerService.urlPrefix("/teasmart") + "/uploads/20260101/abc.jpg";
        assertThat(url).isEqualTo("/teasmart/uploads/20260101/abc.jpg");
    }

    @Test
    @DisplayName("合法 PNG 和 JPEG 魔数文件上传成功")
    void uploadAcceptsValidPngAndJpeg(@TempDir Path tempDir) {
        BannerService service = new BannerService(mock(BannerMapper.class));
        ReflectionTestUtils.setField(service, "uploadDir", tempDir.toString());
        ReflectionTestUtils.setField(service, "basePath", "/teasmart");

        byte[] pngBytes = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        MockMultipartFile pngFile = new MockMultipartFile("file", "tea.png", "image/png", pngBytes);
        String pngUrl = service.upload(pngFile);
        assertThat(pngUrl).startsWith("/teasmart/uploads/").endsWith(".png");

        byte[] jpegBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10};
        MockMultipartFile jpegFile = new MockMultipartFile("file", "tea.jpg", "image/jpeg", jpegBytes);
        String jpegUrl = service.upload(jpegFile);
        assertThat(jpegUrl).startsWith("/teasmart/uploads/").endsWith(".jpg");
    }

    @Test
    @DisplayName("伪装成 .jpg 的非图片内容应拒绝上传")
    void uploadRejectsFakeJpgFile(@TempDir Path tempDir) {
        BannerService service = new BannerService(mock(BannerMapper.class));
        ReflectionTestUtils.setField(service, "uploadDir", tempDir.toString());
        ReflectionTestUtils.setField(service, "basePath", "/teasmart");

        byte[] fakeBytes = "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile fakeJpg = new MockMultipartFile("file", "evil.jpg", "image/jpeg", fakeBytes);

        assertThatThrownBy(() -> service.upload(fakeJpg))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("文件内容不是有效的图片格式");
    }
}
