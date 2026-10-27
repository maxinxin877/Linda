package com.minicoze.server.mock;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * mock 启动日志里给出的 base-url 计算。
 *
 * <p>这条地址是联调时唯一能抄的「正确答案」：`minicoze.model-service.base-url` 默认值
 * {@code http://localhost:8080/api} 不带 {@code /mock-model-service}，
 * 用默认值会让 RAG 调列表接口 404。端口非 8080 时也必须照实打出来。
 */
@DisplayName("Mock 启动提示里的 base-url")
class MockModelServiceStartupLoggerTest {

    @Test
    @DisplayName("默认端口 8080 + context-path /api")
    void defaultBaseUrl() {
        MockEnvironment environment = new MockEnvironment();
        assertThat(new MockModelServiceStartupLogger(environment).requiredBaseUrl())
                .isEqualTo("http://localhost:8080/api/mock-model-service");
    }

    @Test
    @DisplayName("端口不是 8080 时照实展开")
    void nonDefaultPort() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("server.port", "9090")
                .withProperty("server.servlet.context-path", "/api");
        assertThat(new MockModelServiceStartupLogger(environment).requiredBaseUrl())
                .isEqualTo("http://localhost:9090/api/mock-model-service");
    }

    @Test
    @DisplayName("无 context-path 时不拼多余的斜杠")
    void withoutContextPath() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("server.port", "8080")
                .withProperty("server.servlet.context-path", "");
        assertThat(new MockModelServiceStartupLogger(environment).requiredBaseUrl())
                .isEqualTo("http://localhost:8080/mock-model-service");
    }
}
