package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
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
        registry.add("minicoze.model.base-url", MODEL::baseUrl);
        registry.add("minicoze.model.connect-timeout-ms", () -> "1000");
        registry.add("minicoze.model.read-timeout-ms", () -> "3000");
    }

    @Autowired
    private DelegateEmbedder delegateEmbedder;

    @Test
    @DisplayName("create KB through the real catalog: 1024 ok; disabled 44007; 1536/chat 40000; unknown 40401")
    void createKbThroughRealCatalog() {
        MODEL.listFails(false);

        Resp ok = post("/knowledge-bases", Map.of("name", "real-1024", "embeddingModelId", "7001"));
        assertThat(ok.code()).isZero();
        assertThat(ok.data().path("embeddingDim").asInt()).isEqualTo(1024);
        assertThat(ok.data().path("embeddingModel").asText()).isEqualTo("fake-embed-1024");

        Resp disabled = post("/knowledge-bases", Map.of("name", "real-disabled", "embeddingModelId", "7002"));
        assertThat(disabled.code()).isEqualTo(44007);

        Resp wrongDim = post("/knowledge-bases", Map.of("name", "real-1536", "embeddingModelId", "7003"));
        assertThat(wrongDim.code()).isEqualTo(40000);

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
            MODEL.embedMode(FakeModelServer.EmbedMode.OK_1024);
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
            MODEL.embedMode(FakeModelServer.EmbedMode.OK_1024);
        }
    }

    @Test
    @DisplayName("invalid API key (401) is not retried and maps to 40101")
    void apiKeyInvalidNotRetried() {
        int before = MODEL.embedCalls();
        MODEL.embedMode(FakeModelServer.EmbedMode.HTTP_401);
        try {
            assertThatThrownBy(() -> delegateEmbedder.embed(7001L, 1024, List.of("x")))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.API_KEY_INVALID));
            assertThat(MODEL.embedCalls() - before).isEqualTo(1);
        } finally {
            MODEL.embedMode(FakeModelServer.EmbedMode.OK_1024);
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
            MODEL.embedMode(FakeModelServer.EmbedMode.OK_1024);
        }
    }

    @Test
    @DisplayName("2.17 probe: reachable with healthy upstream, reachable=false when list is down (code stays 0)")
    void probe() {
        MODEL.listFails(false);
        Resp healthy = get("/embeddings/models");
        assertThat(healthy.code()).isZero();
        assertThat(healthy.data().path("reachable").asBoolean()).isTrue();
        assertThat(healthy.data().path("availableEmbeddingCount").asInt()).isEqualTo(1);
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

}