package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.service.EmbeddingCredentialProvider;
import com.minicoze.server.knowledge.support.FakeEmbeddingProviderServer;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

/**
 * 直连模型服务商的取向量主路径（不依赖数据库与 Spring 上下文）。
 *
 * <p>覆盖：分批、维度护栏、凭据缺失时的明确报错。
 */
@DisplayName("Embedding 直连：主路径")
class DirectEmbedderCallTest {

    private static final FakeEmbeddingProviderServer PROVIDER = new FakeEmbeddingProviderServer(
            (text, dim) -> {
                float[] vector = new float[dim];
                vector[0] = 0.05f;
                return vector;
            },
            FakeEmbeddingProviderServer.dimOf(Map.of("m-1024", 1024)));

    @SuppressWarnings("unchecked")
    private DirectEmbedder embedder(int batchSize) {
        EmbeddingCredentialProvider provider = modelConfigId ->
                new EmbeddingCredentialProvider.EmbeddingCredential("k", PROVIDER.baseUrl(), "m-1024");
        ObjectProvider<EmbeddingCredentialProvider> holder = mock(ObjectProvider.class);
        when(holder.getIfAvailable()).thenReturn(provider);
        DirectEmbedder embedder = new DirectEmbedder(holder, RestClient.builder().build());
        ReflectionTestUtils.setField(embedder, "batchSize", batchSize);
        return embedder;
    }

    @Test
    @DisplayName("按批大小切分请求，返回条数与顺序与输入一一对应")
    void batchesRequests() {
        int before = PROVIDER.calls();
        List<float[]> vectors = embedder(2).embed(1L, 1024,
                List.of("a", "b", "c", "d", "e"));

        assertThat(vectors).hasSize(5);
        assertThat(vectors).allSatisfy(v -> assertThat(v.length).isEqualTo(1024));
        assertThat(PROVIDER.calls() - before).isEqualTo(3);
    }

    @Test
    @DisplayName("服务商返回的维度与知识库冻结维度不符 → 44003")
    void dimensionMismatchIsRejected() {
        PROVIDER.mode(FakeEmbeddingProviderServer.Mode.WRONG_DIM_1536);
        try {
            assertThatThrownBy(() -> embedder(32).embed(1L, 1024, List.of("a")))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.VECTOR_DIM_MISMATCH));
        } finally {
            PROVIDER.mode(FakeEmbeddingProviderServer.Mode.OK);
        }
    }

    @Test
    @DisplayName("模型管理未注入凭据 provider → 40000，不静默兜底")
    void missingProviderFailsLoudly() {
        @SuppressWarnings("unchecked")
        ObjectProvider<EmbeddingCredentialProvider> holder = mock(ObjectProvider.class);
        when(holder.getIfAvailable()).thenReturn(null);
        DirectEmbedder embedder = new DirectEmbedder(holder, RestClient.builder().build());

        assertThatThrownBy(() -> embedder.embed(1L, 1024, List.of("a")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PARAM_INVALID));
    }

    @Test
    @DisplayName("凭据不完整（缺 baseUrl）→ 40000")
    void incompleteCredentialIsRejected() {
        EmbeddingCredentialProvider provider = modelConfigId ->
                new EmbeddingCredentialProvider.EmbeddingCredential("k", "  ", "m");
        @SuppressWarnings("unchecked")
        ObjectProvider<EmbeddingCredentialProvider> holder = mock(ObjectProvider.class);
        when(holder.getIfAvailable()).thenReturn(provider);
        DirectEmbedder embedder = new DirectEmbedder(holder, RestClient.builder().build());

        assertThatThrownBy(() -> embedder.embed(1L, 1024, List.of("a")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PARAM_INVALID));
    }

    @Test
    @DisplayName("modelConfigId 为空 → 40000（知识库未绑定 Embedding 模型）")
    void nullModelConfigIdIsRejected() {
        assertThatThrownBy(() -> embedder(32).embed(null, 1024, List.of("a")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PARAM_INVALID));
    }
}
