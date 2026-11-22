package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.service.EmbeddingCredentialProvider;
import com.minicoze.server.knowledge.service.ModelCatalogClient;
import com.minicoze.server.knowledge.service.impl.DirectEmbedder;
import com.minicoze.server.knowledge.support.FakeEmbeddingProviderServer;
import com.minicoze.server.knowledge.support.RagInfraTestBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/**
 * Stage 2 acceptance：{@link DirectEmbedder} 真打 OpenAI 兼容服务商 HTTP。
 *
 * <p>🔴 模型目录走进程内 stub（{@link CatalogStubConfig}），不连真实模型管理；
 * 服务商那一跳是真 HTTP：{@code FakeEmbeddingProviderServer} 顶在 127.0.0.1 随机端口。
 * 凭据由 {@link CredentialStubConfig} 下发，{@code (apiKey, baseUrl, modelName)} 直指
 * 上面那个假服务商。
 *
 * <p>本用例只验 DirectEmbedder 的分批 / 维度守卫 / 重试 / 401 不重试 / 未知模型报错，
 * 建库归类那一面由 {@code KbCrudAcceptanceTest} 覆盖。
 */
@DisplayName("Stage 2 - embedding 直连服务商验收")
@Import({EmbeddingDirectCallAcceptanceTest.CatalogStubConfig.class,
        EmbeddingDirectCallAcceptanceTest.CredentialStubConfig.class})
class EmbeddingDirectCallAcceptanceTest extends RagInfraTestBase {

    private static final long MODEL_1024 = 9001L;
    private static final long MODEL_1536 = 9003L;
    private static final long MODEL_UNKNOWN = 9999L;

    private static final String NAME_1024 = "stub-embed-1024";
    private static final String NAME_1536 = "stub-embed-1536";

    private static final FakeEmbeddingProviderServer PROVIDER = new FakeEmbeddingProviderServer(
            (text, dim) -> {
                float[] vector = new float[dim];
                vector[0] = 0.05f;
                return vector;
            },
            FakeEmbeddingProviderServer.dimOf(Map.of(NAME_1024, 1024, NAME_1536, 1536)));

    @Autowired
    private DirectEmbedder directEmbedder;

    @Test
    @DisplayName("直连分批（size 2）并接受 1024 维；1536 维响应 -> 44003")
    void batchingAndDimensionGuard() {
        int before = PROVIDER.calls();
        List<float[]> vectors = directEmbedder.embed(MODEL_1024, 1024,
                List.of("return policy", "refund policy", "invoice"));
        assertThat(vectors).hasSize(3);
        assertThat(vectors).allSatisfy(v -> assertThat(v.length).isEqualTo(1024));
        // embed-batch-size=2（见 RagInfraTestBase），3 条文本 → 2 批
        assertThat(PROVIDER.calls() - before).isEqualTo(2);

        PROVIDER.mode(FakeEmbeddingProviderServer.Mode.WRONG_DIM_1536);
        try {
            assertThatThrownBy(() -> directEmbedder.embed(MODEL_1024, 1024, List.of("return policy")))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.VECTOR_DIM_MISMATCH));
        } finally {
            PROVIDER.mode(FakeEmbeddingProviderServer.Mode.OK);
        }
    }

    @Test
    @DisplayName("5xx is retried twice (0.5s + 2s) then surfaces as 50201")
    void retryThenUpstreamError() {
        int before = PROVIDER.calls();
        PROVIDER.mode(FakeEmbeddingProviderServer.Mode.HTTP_500);
        try {
            assertThatThrownBy(() -> directEmbedder.embed(MODEL_1024, 1024, List.of("return policy")))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_ERROR));
            assertThat(PROVIDER.calls() - before).isEqualTo(3);
        } finally {
            PROVIDER.mode(FakeEmbeddingProviderServer.Mode.OK);
        }
    }

    @Test
    @DisplayName("服务商 401（Key 无效）不重试，报 40101 API_KEY_INVALID")
    void apiKeyInvalidNotRetried() {
        int before = PROVIDER.calls();
        PROVIDER.mode(FakeEmbeddingProviderServer.Mode.HTTP_401);
        try {
            assertThatThrownBy(() -> directEmbedder.embed(MODEL_1024, 1024, List.of("x")))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.API_KEY_INVALID));
            assertThat(PROVIDER.calls() - before).isEqualTo(1);
        } finally {
            PROVIDER.mode(FakeEmbeddingProviderServer.Mode.OK);
        }
    }

    @Test
    @DisplayName("凭据下发对未知模型报错 → 40401，不静默兜底")
    void unknownModelCredentialFailsLoudly() {
        assertThatThrownBy(() -> directEmbedder.embed(MODEL_UNKNOWN, 1024, List.of("x")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MODEL_CONFIG_NOT_FOUND));
    }

    @Test
    @DisplayName("2.17 probe: reachable=true when catalog non-empty and provider answers")
    void probe() {
        Resp healthy = get("/embeddings/models");
        assertThat(healthy.code()).isZero();
        assertThat(healthy.data().path("reachable").asBoolean()).isTrue();
        assertThat(healthy.data().path("listReachable").asBoolean()).isTrue();
        assertThat(healthy.data().path("embedReachable").asBoolean()).isTrue();
        assertThat(healthy.data().path("availableEmbeddingCount").asInt()).isEqualTo(2);
    }

    /** 进程内模型目录：只出建库/检索需要的元数据，不查真表。 */
    @TestConfiguration
    static class CatalogStubConfig {

        @Bean
        @Primary
        ModelCatalogClient stubCatalogClient() {
            List<ModelCatalogClient.EmbeddingModel> all = List.of(
                    new ModelCatalogClient.EmbeddingModel(
                            MODEL_1024, "stub-1024", NAME_1024, "stub", 1024, "active", "embedding", null),
                    new ModelCatalogClient.EmbeddingModel(
                            MODEL_1536, "stub-1536", NAME_1536, "stub", 1536, "active", "embedding", null));
            return new ModelCatalogClient() {
                @Override
                public List<EmbeddingModel> listEmbeddingModels() {
                    return all;
                }

                @Override
                public List<EmbeddingModel> listEmbeddingModelsFresh() {
                    return all;
                }

                @Override
                public EmbeddingModel requireEmbeddingModel(Long modelConfigId, Long viewerId) {
                    return all.stream()
                            .filter(m -> m.id().equals(modelConfigId))
                            .findFirst()
                            .orElseThrow(() -> new BusinessException(
                                    ErrorCode.MODEL_CONFIG_NOT_FOUND, "embedding model not found"));
                }
            };
        }
    }

    /** 凭据下发：RAG 传 modelConfigId，这里回 (apiKey, baseUrl, modelName)，baseUrl 直指假服务商。 */
    @TestConfiguration
    static class CredentialStubConfig {

        @Bean
        @Primary
        EmbeddingCredentialProvider stubEmbeddingCredentialProvider() {
            return modelConfigId -> {
                String modelName = switch (String.valueOf(modelConfigId)) {
                    case "9001" -> NAME_1024;
                    case "9003" -> NAME_1536;
                    default -> throw new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND,
                            "Embedding 模型配置不存在或已删除");
                };
                return new EmbeddingCredentialProvider.EmbeddingCredential(
                        "fake-api-key", PROVIDER.baseUrl(), modelName);
            };
        }
    }
}
