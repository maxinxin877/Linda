package com.minicoze.server.security;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * {@link PathAwareFrameOptionsHeaderWriter} 的路径判定单测。
 *
 * <p>只有 {@code /upload/files/{id}/raw} 能拿到 SAMEORIGIN，其余路径必须仍是 DENY，
 * 否则等于全局削弱点击劫持防护。
 */
@DisplayName("X-Frame-Options 路径级判定")
class PathAwareFrameOptionsHeaderWriterTest {

    private final PathAwareFrameOptionsHeaderWriter writer = new PathAwareFrameOptionsHeaderWriter();

    private boolean isRaw(String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI(uri);
        return PathAwareFrameOptionsHeaderWriter.isRawPath(request);
    }

    @Test
    @DisplayName("命中 /upload/files/{id}/raw")
    void rawPathMatches() {
        assertThat(isRaw("/api/upload/files/2118919597172400130/raw")).isTrue();
    }

    @Test
    @DisplayName("无 context-path 也命中")
    void rawPathMatchesWithoutContextPath() {
        assertThat(isRaw("/upload/files/123/raw")).isTrue();
    }

    @Test
    @DisplayName("普通业务接口不命中")
    void businessPathDoesNotMatch() {
        assertThat(isRaw("/api/upload/files")).isFalse();
        assertThat(isRaw("/api/knowledge-bases")).isFalse();
        assertThat(isRaw("/api/health")).isFalse();
    }

    @Test
    @DisplayName("文件 id 必须是数字")
    void nonNumericIdDoesNotMatch() {
        assertThat(isRaw("/api/upload/files/abc/raw")).isFalse();
    }

    @Test
    @DisplayName("末段不是 raw 就不命中")
    void nonRawTailDoesNotMatch() {
        assertThat(isRaw("/api/upload/files/123/preview")).isFalse();
        assertThat(isRaw("/api/upload/files/123")).isFalse();
    }

    @Test
    @DisplayName("父目录必须是 files")
    void wrongParentDoesNotMatch() {
        assertThat(isRaw("/api/other/123/raw")).isFalse();
    }

    @Test
    @DisplayName("写出的头：raw 路径 SAMEORIGIN，其它路径 DENY")
    void writesExpectedHeaderValue() {
        MockHttpServletRequest rawRequest = new MockHttpServletRequest();
        rawRequest.setRequestURI("/api/upload/files/123/raw");
        MockHttpServletResponse rawResponse = new MockHttpServletResponse();
        writer.writeHeaders(rawRequest, rawResponse);
        assertThat(rawResponse.getHeader("X-Frame-Options")).isEqualTo("SAMEORIGIN");

        MockHttpServletRequest otherRequest = new MockHttpServletRequest();
        otherRequest.setRequestURI("/api/knowledge-bases");
        MockHttpServletResponse otherResponse = new MockHttpServletResponse();
        writer.writeHeaders(otherRequest, otherResponse);
        assertThat(otherResponse.getHeader("X-Frame-Options")).isEqualTo("DENY");
    }
}
