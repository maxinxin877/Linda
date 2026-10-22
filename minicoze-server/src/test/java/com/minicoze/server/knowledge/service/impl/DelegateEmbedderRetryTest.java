package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.model.BusinessException;
import com.minicoze.server.knowledge.service.ModelCatalogClient;
import com.minicoze.server.knowledge.vo.EmbeddingProbeVO;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * 委托 Embedding 的重试语义：只有显式标记为「可重试」的上游失败才重试。
 *
 * <p>403/400/404 这类重试无意义的失败若被重试，既拖慢索引又掩盖真实原因
 * （比如 base-url 配错时，正确的做法是让人看见「接口不存在」而不是等 3 次退避）。
 */
@DisplayName("Embedding 重试：只重试可重试的上游失败")
class DelegateEmbedderRetryTest {

    private static class CountingClient implements ModelCatalogClient {
        private final AtomicInteger calls = new AtomicInteger();
        private final BusinessException failure;

        CountingClient(BusinessException failure) {
            this.failure = failure;
        }

        @Override
        public List<EmbeddingModel> listEmbeddingModels() {
            return List.of();
        }

        @Override
        public EmbeddingModel requireEmbeddingModel(Long modelConfigId) {
            throw failure;
        }

        @Override
        public EmbedResult embed(Long modelConfigId, List<String> inputs) {
            calls.incrementAndGet();
            throw failure;
        }

        @Override
        public EmbeddingProbeVO probe() {
            return new EmbeddingProbeVO(false, false, 0);
        }
    }

    @Test
    @DisplayName("可重试失败 → 重试到上限")
    void retryableFailureRetries() {
        CountingClient client = new CountingClient(
                new RetryableUpstreamException("upstream 5xx"));
        DelegateEmbedder embedder = new DelegateEmbedder(client);

        assertThatThrownBy(() -> embedder.embed(1L, 1024, List.of("a")))
                .isInstanceOf(RetryableUpstreamException.class);
        // 首次 + 2 次退避重试
        assertThat(client.calls.get()).isEqualTo(3);
    }

    @Test
    @DisplayName("不可重试失败 → 只调一次")
    void nonRetryableFailureDoesNotRetry() {
        CountingClient client = new CountingClient(
                new BusinessException(ErrorCode.UPSTREAM_ERROR, "403 权限不足"));
        DelegateEmbedder embedder = new DelegateEmbedder(client);

        assertThatThrownBy(() -> embedder.embed(1L, 1024, List.of("a")))
                .isInstanceOf(BusinessException.class);
        assertThat(client.calls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("embed 路径 HTTP 403 + 响应体 50201 → 不可重试（不白跑退避）")
    void clientErrorWithRetryableBusinessCodeIsDemoted() {
        BusinessException ex = translate(403, "{\"code\":50201,\"message\":\"forbidden\"}");

        assertThat(ex).isNotInstanceOf(RetryableUpstreamException.class);
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_ERROR);
        // 降级只改「能不能重试」，错误码与文案保留
        assertThat(ex.getMessage()).contains("Embedding");
    }

    @Test
    @DisplayName("embed 路径 HTTP 429/5xx + 响应体 50201 → 仍然可重试")
    void serverSideWithRetryableBusinessCodeStaysRetryable() {
        assertThat(translate(429, "{\"code\":50201}")).isInstanceOf(RetryableUpstreamException.class);
        assertThat(translate(503, "{\"code\":50201}")).isInstanceOf(RetryableUpstreamException.class);
    }

    @Test
    @DisplayName("降级后的失败在委托层只调一次")
    void demotedFailureIsNotRetried() {
        CountingClient client = new CountingClient(
                translate(403, "{\"code\":50201,\"message\":\"forbidden\"}"));
        DelegateEmbedder embedder = new DelegateEmbedder(client);

        assertThatThrownBy(() -> embedder.embed(1L, 1024, List.of("a")))
                .isInstanceOf(BusinessException.class);
        assertThat(client.calls.get()).isEqualTo(1);
    }

    /** 走真实的 embed 响应翻译逻辑，保证测试覆盖的是生产路径 */
    private static BusinessException translate(int status, String body) {
        ModelCatalogClientImpl client = new ModelCatalogClientImpl(
                RestClient.builder().build(), new ObjectMapper());
        return client.translateResponse(status, body);
    }
}
