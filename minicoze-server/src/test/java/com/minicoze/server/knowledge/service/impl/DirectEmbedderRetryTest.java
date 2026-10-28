package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.service.EmbeddingCredentialProvider;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.client.RestClient;

/**
 * 直连 Embedding 的重试语义：只有显式标记为「可重试」的上游失败才重试。
 *
 * <p>403/400/404、Key 失效这类重试无意义的失败若被重试，既拖慢索引又掩盖真实原因
 * （比如 base-url 配错时，正确的做法是让人看见「接口不存在」而不是等 3 次退避）。
 */
@DisplayName("Embedding 直连重试：只重试可重试的上游失败")
class DirectEmbedderRetryTest {

    /** 起一个只回固定状态码的最小 HTTP 服务 */
    private static final class StatusServer implements AutoCloseable {
        private final HttpServer server;
        private final AtomicInteger calls = new AtomicInteger();
        private final int status;

        StatusServer(int status) {
            this.status = status;
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                server.createContext("/embeddings", this::handle);
                server.start();
            } catch (IOException e) {
                throw new IllegalStateException("failed to start status server", e);
            }
        }

        private void handle(HttpExchange exchange) throws IOException {
            calls.incrementAndGet();
            byte[] body = "{\"error\":{\"message\":\"boom\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
            exchange.close();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        int calls() {
            return calls.get();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    @SuppressWarnings("unchecked")
    private DirectEmbedder embedderFor(String baseUrl) {
        EmbeddingCredentialProvider provider = modelConfigId ->
                new EmbeddingCredentialProvider.EmbeddingCredential("k", baseUrl, "m");
        ObjectProvider<EmbeddingCredentialProvider> providerHolder = mock(ObjectProvider.class);
        when(providerHolder.getIfAvailable()).thenReturn(provider);
        return new DirectEmbedder(providerHolder, RestClient.builder().build());
    }

    @Test
    @DisplayName("5xx → 可重试：首次 + 2 次退避重试后仍失败")
    void serverErrorIsRetried() {
        try (StatusServer server = new StatusServer(500)) {
            DirectEmbedder embedder = embedderFor(server.baseUrl());

            assertThatThrownBy(() -> embedder.embed(1L, 1024, List.of("a")))
                    .isInstanceOf(RetryableUpstreamException.class);
            assertThat(server.calls()).isEqualTo(3);
        }
    }

    @Test
    @DisplayName("429 → 可重试（同 5xx 口径）")
    void rateLimitedIsRetried() {
        try (StatusServer server = new StatusServer(429)) {
            DirectEmbedder embedder = embedderFor(server.baseUrl());

            assertThatThrownBy(() -> embedder.embed(1L, 1024, List.of("a")))
                    .isInstanceOf(RetryableUpstreamException.class);
            assertThat(server.calls()).isEqualTo(3);
        }
    }

    @Test
    @DisplayName("403 → 不可重试：只调一次")
    void forbiddenIsNotRetried() {
        try (StatusServer server = new StatusServer(403)) {
            DirectEmbedder embedder = embedderFor(server.baseUrl());

            assertThatThrownBy(() -> embedder.embed(1L, 1024, List.of("a")))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_ERROR))
                    .isNotInstanceOf(RetryableUpstreamException.class);
            assertThat(server.calls()).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("404 → 不可重试（地址/模型名配错，重试无意义）")
    void notFoundIsNotRetried() {
        try (StatusServer server = new StatusServer(404)) {
            DirectEmbedder embedder = embedderFor(server.baseUrl());

            assertThatThrownBy(() -> embedder.embed(1L, 1024, List.of("a")))
                    .isInstanceOf(BusinessException.class)
                    .isNotInstanceOf(RetryableUpstreamException.class);
            assertThat(server.calls()).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("401 → 不可重试，报 40101 API_KEY_INVALID")
    void unauthorizedIsApiKeyInvalid() {
        try (StatusServer server = new StatusServer(401)) {
            DirectEmbedder embedder = embedderFor(server.baseUrl());

            assertThatThrownBy(() -> embedder.embed(1L, 1024, List.of("a")))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.API_KEY_INVALID))
                    .isNotInstanceOf(RetryableUpstreamException.class);
            assertThat(server.calls()).isEqualTo(1);
        }
    }
}
