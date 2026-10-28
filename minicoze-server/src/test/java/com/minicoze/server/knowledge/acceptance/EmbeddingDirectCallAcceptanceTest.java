package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.service.EmbeddingCredentialProvider;
import com.minicoze.server.knowledge.service.impl.DirectEmbedder;
import com.minicoze.server.knowledge.support.FakeEmbeddingProviderServer;
import com.minicoze.server.knowledge.support.FakeModelServer;
import com.minicoze.server.knowledge.support.RagInfraTestBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Stage 2 acceptance: real ModelCatalogClientImpl（模型管理列表）+ real DirectEmbedder
 * （直连模型服务商）against two fake upstreams over real HTTP.
 *
 * <p>🔴 两个上游各由一个替身顶着，协议各不相同：
 * <ul>
 *   <li>模型管理：{@code GET {base-url}/models} → {@code FakeModelServer}</li>
 *   <li>服务商：{@code POST {baseUrl}/embeddings}（OpenAI 兼容）→ {@code FakeEmbeddingProviderServer}</li>
 * </ul>
 */
@DisplayName("Stage 2 - embedding 直连服务商验收")
@Import(EmbeddingDirectCallAcceptanceTest.CredentialConfig.class)
class EmbeddingDirectCallAcceptanceTest extends RagInfraTestBase {

    private static final FakeModelServer MODEL = new FakeModelServer();
    private static final FakeEmbeddingProviderServer PROVIDER = new FakeEmbeddingProviderServer(
            (text, dim) -> {
                float[] vector = new float[dim];
                vector[0] = 0.05f;
                return vector;
            },
            FakeEmbeddingProviderServer.dimOf(Map.of(
                    "fake-embed-1024", 1024,
                    "fake-embed-1536", 1536)));

    @DynamicPropertySource
    static void modelProperties(DynamicPropertyRegistry registry) {
        registry.add("minicoze.model-service.base-url", MODEL::baseUrl);
        registry.add("minicoze.model-service.connect-timeout-ms", () -> "1000");
        registry.add("minicoze.model-service.read-timeout-ms", () -> "3000");
    }

    @Autowired
    private DirectEmbedder directEmbedder;

    @Test
    @DisplayName("create KB through the real catalog: 1024/1536 ok; disabled 44007; chat 40000; unknown 40401")
    void createKbThroughRealCatalog() {
        MODEL.listFails(false);

        Resp ok = post("/knowledge-bases", Map.of("name", "real-1024", "embeddingModelId", "7001"));
        assertThat(ok.code()).isZero();
        assertThat(ok.data().path("embeddingDim").asInt()).isEqualTo(1024);
        assertThat(ok.data().path("embeddingModel").asText()).isEqualTo("fake-embed-1024");

        Resp disabled = post("/knowledge-bases", Map.of("name", "real-disabled", "embeddingModelId", "7002"));
        assertThat(disabled.code()).isEqualTo(44007);

        // 维度限制已放开：1536 维模型可以建库
        Resp dim1536 = post("/knowledge-bases", Map.of("name", "real-1536", "embeddingModelId", "7003"));
        assertThat(dim1536.code()).isZero();
        assertThat(dim1536.data().path("embeddingDim").asInt()).isEqualTo(1536);

        Resp chat = post("/knowledge-bases", Map.of("name", "real-chat", "embeddingModelId", "7004"));
        assertThat(chat.code()).isEqualTo(40000);

        Resp unknown = post("/knowledge-bases", Map.of("name", "real-unknown", "embeddingModelId", "7999"));
        assertThat(unknown.status()).isEqualTo(404);
        assertThat(unknown.code()).isEqualTo(40401);
    }

    @Test
    @DisplayName("直连分批（size 2）并接受 1024 维；1536 维响应 -> 44003")
    void batchingAndDimensionGuard() {
        int before = PROVIDER.calls();
        List<float[]> vectors = directEmbedder.embed(7001L, 1024,
                List.of("return policy", "refund policy", "invoice"));
        assertThat(vectors).hasSize(3);
        assertThat(vectors).allSatisfy(v -> assertThat(v.length).isEqualTo(1024));
        assertThat(PROVIDER.calls() - before).isEqualTo(2);

        PROVIDER.mode(FakeEmbeddingProviderServer.Mode.WRONG_DIM_1536);
        try {
            assertThatThrownBy(() -> directEmbedder.embed(7001L, 1024, List.of("return policy")))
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
            assertThatThrownBy(() -> directEmbedder.embed(7001L, 1024, List.of("return policy")))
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
            assertThatThrownBy(() -> directEmbedder.embed(7001L, 1024, List.of("x")))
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
        assertThatThrownBy(() -> directEmbedder.embed(7999L, 1024, List.of("x")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MODEL_CONFIG_NOT_FOUND));
    }

    @Test
    @DisplayName("2.17 probe: reachable with healthy upstream, reachable=false when list is down (code stays 0)")
    void probe() {
        MODEL.listFails(false);
        Resp healthy = get("/embeddings/models");
        assertThat(healthy.code()).isZero();
        assertThat(healthy.data().path("reachable").asBoolean()).isTrue();
        // 正式列表接口返回全部「active + embedding」的模型：1024 维与 1536 维都算可用
        // （维度是建库时按 1..2000 拦的，不是可用性）
        assertThat(healthy.data().path("availableEmbeddingCount").asInt()).isEqualTo(2);
        assertThat(healthy.data().path("listReachable").asBoolean()).isTrue();
        assertThat(healthy.data().path("embedReachable").asBoolean()).isTrue();

        MODEL.listFails(true);
        try {
            Resp down = get("/embeddings/models");
            assertThat(down.code()).isZero();
            assertThat(down.data().path("reachable").asBoolean()).isFalse();
            assertThat(down.data().path("listReachable").asBoolean()).isFalse();
            assertThat(down.data().path("embedReachable").asBoolean()).isFalse();
        } finally {
            MODEL.listFails(false);
        }
    }

    @Test
    @DisplayName("模型列表跨页时，排在后页的模型仍能按类型归类（不是「不存在」）")
    void catalogPaginatesThroughAllPages() {
        // 把对方接口的 pageSize 上限压到 2，逼出「RAG 必须翻页拉全」的场景
        MODEL.pageSizeCap(2);
        try {
            // 7004 是 chat 模型，排在第 4 位 —— 只取第一页会误判成 40401「不存在」
            Resp chat = post("/knowledge-bases", Map.of("name", "paged-chat", "embeddingModelId", "7004"));
            assertThat(chat.code()).isEqualTo(40000);

            // 7002 停用模型在第 2 页 —— 必须归 44007 而不是 40401
            Resp disabled = post("/knowledge-bases", Map.of("name", "paged-disabled", "embeddingModelId", "7002"));
            assertThat(disabled.code()).isEqualTo(44007);
        } finally {
            MODEL.pageSizeCap(100);
        }
    }

    /** 凭据下发通道的替身：模型管理（基础 D）那一侧 */
    @TestConfiguration
    static class CredentialConfig {

        @Bean
        EmbeddingCredentialProvider fakeCredentialProvider() {
            return modelConfigId -> {
                String modelName = switch (String.valueOf(modelConfigId)) {
                    case "7001" -> "fake-embed-1024";
                    case "7003" -> "fake-embed-1536";
                    case "7002" -> throw new BusinessException(ErrorCode.MODEL_STATUS_ILLEGAL,
                            "Embedding 模型配置已停用");
                    case "7004" -> throw new BusinessException(ErrorCode.PARAM_INVALID,
                            "引用的模型不是 Embedding 类型");
                    default -> throw new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND,
                            "Embedding 模型配置不存在或已删除");
                };
                return new EmbeddingCredentialProvider.EmbeddingCredential(
                        "fake-api-key", PROVIDER.baseUrl(), modelName);
            };
        }
    }
}
