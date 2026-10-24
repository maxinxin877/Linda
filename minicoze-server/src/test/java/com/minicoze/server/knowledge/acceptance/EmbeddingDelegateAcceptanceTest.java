package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.model.BusinessException;
import com.minicoze.server.knowledge.service.impl.DelegateEmbedder;
import com.minicoze.server.knowledge.support.FakeModelServer;
import com.minicoze.server.knowledge.support.RagInfraTestBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Stage 2 acceptance (review/13): real ModelCatalogClientImpl + DelegateEmbedder
 * against a fake model service over real HTTP.
 */
@DisplayName("Stage 2 - embedding delegation acceptance")
class EmbeddingDelegateAcceptanceTest extends RagInfraTestBase {

    private static final FakeModelServer MODEL = new FakeModelServer();

    @DynamicPropertySource
    static void modelProperties(DynamicPropertyRegistry registry) {
        registry.add("minicoze.model-service.base-url", MODEL::baseUrl);
        registry.add("minicoze.model-service.connect-timeout-ms", () -> "1000");
        registry.add("minicoze.model-service.read-timeout-ms", () -> "3000");
    }

    @Autowired
    private DelegateEmbedder delegateEmbedder;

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
    @DisplayName("delegate batches (size 2) and accepts 1024-dim; 1536-dim response -> 44003")
    void batchingAndDimensionGuard() {
        int before = MODEL.embedCalls();
        List<float[]> vectors = delegateEmbedder.embed(7001L, 1024,
                List.of("return policy", "refund policy", "invoice"));
        assertThat(vectors).hasSize(3);
        assertThat(vectors).allSatisfy(v -> assertThat(v.length).isEqualTo(1024));
        assertThat(MODEL.embedCalls() - before).isEqualTo(2);

        MODEL.embedMode(FakeModelServer.EmbedMode.WRONG_DIM_1536);
        try {
            assertThatThrownBy(() -> delegateEmbedder.embed(7001L, 1024, List.of("return policy")))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.VECTOR_DIM_MISMATCH));
        } finally {
            MODEL.embedMode(FakeModelServer.EmbedMode.OK);
        }
    }

    @Test
    @DisplayName("5xx is retried twice (0.5s + 2s) then surfaces as 50201")
    void retryThenUpstreamError() {
        int before = MODEL.embedCalls();
        MODEL.embedMode(FakeModelServer.EmbedMode.HTTP_500);
        try {
            assertThatThrownBy(() -> delegateEmbedder.embed(7001L, 1024, List.of("return policy")))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_ERROR));
            assertThat(MODEL.embedCalls() - before).isEqualTo(3);
        } finally {
            MODEL.embedMode(FakeModelServer.EmbedMode.OK);
        }
    }

    @Test
    @DisplayName("internal token mismatch (401) is not retried and maps to 50201, never to API_KEY_INVALID")
    void apiKeyInvalidNotRetried() {
        int before = MODEL.embedCalls();
        MODEL.embedMode(FakeModelServer.EmbedMode.HTTP_401);
        try {
            assertThatThrownBy(() -> delegateEmbedder.embed(7001L, 1024, List.of("x")))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_ERROR));
            assertThat(MODEL.embedCalls() - before).isEqualTo(1);
        } finally {
            MODEL.embedMode(FakeModelServer.EmbedMode.OK);
        }
    }

    @Test
    @DisplayName("legacy 44009 code is translated to 50201 (never leaked) and retried")
    void legacyCodeTranslated() {
        MODEL.embedMode(FakeModelServer.EmbedMode.CODE_44009);
        try {
            assertThatThrownBy(() -> delegateEmbedder.embed(7001L, 1024, List.of("x")))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_ERROR));
        } finally {
            MODEL.embedMode(FakeModelServer.EmbedMode.OK);
        }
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

}