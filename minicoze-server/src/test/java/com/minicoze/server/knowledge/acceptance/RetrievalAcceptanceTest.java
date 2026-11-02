package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.knowledge.support.Fixtures;
import com.minicoze.server.knowledge.support.RagIntegrationTestBase;
import com.minicoze.server.knowledge.support.StubModelCatalogConfig;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Stage 4 acceptance (review/11 2.11-2.12 / review/12): retrieval semantics,
 * parameter validation, internal-channel auth and retrieve_trace bookkeeping.
 */
@DisplayName("Stage 4 - retrieval acceptance")
class RetrievalAcceptanceTest extends RagIntegrationTestBase {

    private static final String SERVICE_TOKEN = "test-internal-token-0123456789abcdef";

    /**
     * 绑定类用例用的 Agent。
     *
     * <p>🔴 不能再用硬编码的假 id：绑定入口合并到核心 A 后，写操作会先校验
     * {@code agent} 行归属，假 id 直接 40400（合并后这两个用例就是这么挂的）。
     * 只在与绑定相关的两个用例里真建，其它用例 {@code agentId == null} 不建，
     * 免得每个检索用例都白跑一次建 Agent。
     */
    private Long AGENT_ID;

    @Test
    @DisplayName("retrieve-test returns ranked hits without leaking vectors")
    void retrieveTestHits() {
        String kbId = createKb("Retrieval");
        createReadyTextDoc(kbId, Fixtures.text1200());

        Resp resp = post("/knowledge-bases/" + kbId + "/retrieve-test", Map.of(
                "query", Fixtures.QUERY, "topK", 5, "minScore", 0.7));
        assertThat(resp.code()).isZero();
        assertThat(resp.data().path("returnedCount").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(resp.data().path("hits").size()).isGreaterThanOrEqualTo(1);

        JsonNode hit = resp.data().path("hits").get(0);
        assertThat(hit.path("content").asText()).contains("Return policy");
        assertThat(hit.path("score").asDouble()).isGreaterThan(0.7);
        assertThat(hit.path("documentId").asText()).containsOnlyDigits();
        assertThat(hit.path("kbId").asText()).isEqualTo(kbId);
        assertThat(hit.path("kbName").asText()).isEqualTo("Retrieval");
        assertThat(hit.path("documentName").asText()).isNotBlank();
        assertThat(hit.has("embedding")).isFalse();
        assertThat(hit.has("vector")).isFalse();
        assertThat(resp.data().path("top1Score").asDouble()).isCloseTo(hit.path("score").asDouble(), org.assertj.core.data.Offset.offset(1e-6));

        double previous = Double.MAX_VALUE;
        for (JsonNode each : resp.data().path("hits")) {
            double score = each.path("score").asDouble();
            assertThat(score).isLessThanOrEqualTo(previous);
            previous = score;
        }
    }

    @Test
    @DisplayName("0 hits is a normal result: code=0, returnedCount=0, top1Score=null")
    void retrieveTestNoHit() {
        String kbId = createKb("NoHit");
        createReadyTextDoc(kbId, Fixtures.text1200());

        Resp resp = post("/knowledge-bases/" + kbId + "/retrieve-test",
                Map.of("query", Fixtures.NO_HIT_QUERY, "topK", 5, "minScore", 0.7));
        assertThat(resp.code()).isZero();
        assertThat(resp.data().path("returnedCount").asInt()).isZero();
        assertThat(resp.data().path("hits").size()).isZero();
        assertThat(resp.data().path("top1Score").isNull()).isTrue();
    }

    @Test
    @DisplayName("retrieve-test parameter guards: query/topK/minScore/kbId")
    void retrieveTestValidation() {
        String kbId = createKb("Guards");

        assertThat(post("/knowledge-bases/" + kbId + "/retrieve-test", Map.of("query", "")).code())
                .isEqualTo(40000);
        assertThat(post("/knowledge-bases/" + kbId + "/retrieve-test",
                Map.of("query", "x".repeat(2001))).code()).isEqualTo(40000);
        assertThat(post("/knowledge-bases/" + kbId + "/retrieve-test",
                Map.of("query", "x", "topK", 0)).code()).isEqualTo(40000);
        assertThat(post("/knowledge-bases/" + kbId + "/retrieve-test",
                Map.of("query", "x", "topK", 21)).code()).isEqualTo(40000);
        assertThat(post("/knowledge-bases/" + kbId + "/retrieve-test",
                Map.of("query", "x", "minScore", -0.1)).code()).isEqualTo(40000);
        assertThat(post("/knowledge-bases/" + kbId + "/retrieve-test",
                Map.of("query", "x", "minScore", 1.1)).code()).isEqualTo(40000);
        assertThat(post("/knowledge-bases/abc/retrieve-test", Map.of("query", "x")).code())
                .isEqualTo(40000);
        assertThat(post("/knowledge-bases/123456789/retrieve-test", Map.of("query", "x")).code())
                .isEqualTo(44001);
    }

    @Test
    @DisplayName("internal retrieve with explicit kbIds returns hits")
    void internalRetrieveWithKbIds() {
        String kbId = createKb("Internal");
        createReadyTextDoc(kbId, Fixtures.text1200());

        Resp resp = post("/internal/knowledge/retrieve",
                Map.of("query", Fixtures.QUERY, "kbIds", List.of(kbId)),
                Map.of("X-Service-Token", SERVICE_TOKEN));
        assertThat(resp.code()).isZero();
        assertThat(resp.data().path("returnedCount").asInt()).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("internal retrieve guards: >50 kbIds, empty scope, bad id, unknown kb")
    void internalRetrieveValidation() {
        List<String> tooMany = java.util.stream.IntStream.range(0, 51)
                .mapToObj(i -> String.valueOf(1000L + i))
                .toList();
        Resp tooManyResp = post("/internal/knowledge/retrieve",
                Map.of("query", "x", "kbIds", tooMany), Map.of("X-Service-Token", SERVICE_TOKEN));
        assertThat(tooManyResp.code()).isEqualTo(40000);

        Resp emptyScope = post("/internal/knowledge/retrieve",
                Map.of("query", "x", "kbIds", List.of()), Map.of("X-Service-Token", SERVICE_TOKEN));
        assertThat(emptyScope.code()).isEqualTo(40000);

        Resp badId = post("/internal/knowledge/retrieve",
                Map.of("query", "x", "kbIds", List.of("abc")), Map.of("X-Service-Token", SERVICE_TOKEN));
        assertThat(badId.code()).isEqualTo(40000);

        Resp unknownKb = post("/internal/knowledge/retrieve",
                Map.of("query", "x", "kbIds", List.of("123456789")),
                Map.of("X-Service-Token", SERVICE_TOKEN));
        assertThat(unknownKb.code()).isEqualTo(44001);
    }

    @Test
    @DisplayName("every retrieval writes retrieve_trace with the request trace id; repeats are allowed")
    void traceIsWritten() {
        String kbId = createKb("Trace");
        createReadyTextDoc(kbId, Fixtures.text1200());
        String traceId = "0123456789abcdef0123456789abcdef";

        for (int i = 0; i < 2; i++) {
            Resp resp = post("/internal/knowledge/retrieve",
                    Map.of("query", Fixtures.QUERY, "kbIds", List.of(kbId), "conversationId", "777"),
                    Map.of("X-Service-Token", SERVICE_TOKEN, "X-Trace-Id", traceId));
            assertThat(resp.code()).isZero();
        }

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT trace_id, conversation_id, returned_count, top1_score, agent_id, kb_ids "
                        + "FROM retrieve_trace WHERE trace_id = ? ORDER BY created_at", traceId);
        assertThat(rows).hasSize(2);
        assertThat(String.valueOf(rows.get(0).get("conversation_id"))).isEqualTo("777");
        assertThat(((Number) rows.get(0).get("returned_count")).intValue()).isGreaterThanOrEqualTo(1);
        assertThat(rows.get(0).get("top1_score")).isNotNull();
        assertThat(rows.get(0).get("agent_id")).isNull();
        assertThat(String.valueOf(rows.get(0).get("kb_ids"))).contains(kbId);
    }

    @Test
    @DisplayName("conversationId is stored verbatim: non-numeric session ids are not parsed")
    void conversationIdIsStoredVerbatim() {
        String kbId = createKb("ConvId");
        createReadyTextDoc(kbId, Fixtures.text1200());
        String conversationId = "conv-" + java.util.UUID.randomUUID();

        Resp resp = post("/internal/knowledge/retrieve",
                Map.of("query", Fixtures.QUERY, "kbIds", List.of(kbId), "conversationId", conversationId),
                Map.of("X-Service-Token", SERVICE_TOKEN));
        assertThat(resp.code()).isZero();

        String stored = jdbc.queryForObject(
                "SELECT conversation_id FROM retrieve_trace WHERE conversation_id = ?",
                String.class, conversationId);
        assertThat(stored).isEqualTo(conversationId);
    }

    @Test
    @DisplayName("conversationId longer than the DDL column (64) is rejected with 40000")
    void conversationIdLongerThanColumnIsRejected() {
        String kbId = createKb("ConvIdLong");
        createReadyTextDoc(kbId, Fixtures.text1200());

        Resp resp = post("/internal/knowledge/retrieve",
                Map.of("query", Fixtures.QUERY, "kbIds", List.of(kbId),
                        "conversationId", "x".repeat(65)),
                Map.of("X-Service-Token", SERVICE_TOKEN));

        assertThat(resp.code()).isEqualTo(40000);
    }

    @Test
    @DisplayName("agentId scope follows bindings: bound -> hit, unbound -> 0 hits without error")
    void agentScopeFollowsBindings() {
        AGENT_ID = createAgent("retrieval-scope-" + System.nanoTime());
        String kbId = createKb("AgentScope");
        createReadyTextDoc(kbId, Fixtures.text1200());

        Resp bound = put("/agents/" + AGENT_ID + "/knowledge-bases",
                Map.of("items", List.of(Map.of("knowledgeBaseId", kbId))));
        assertThat(bound.code()).as("bind: %s", bound.body()).isZero();

        Resp withBinding = post("/internal/knowledge/retrieve",
                Map.of("query", Fixtures.QUERY, "agentId", String.valueOf(AGENT_ID)),
                Map.of("X-Service-Token", SERVICE_TOKEN));
        assertThat(withBinding.code()).as("retrieve bound: %s", withBinding.body()).isZero();
        assertThat(withBinding.data().path("returnedCount").asInt()).isGreaterThanOrEqualTo(1);

        Resp unbound = delete("/agents/" + AGENT_ID + "/knowledge-bases/" + kbId);
        assertThat(unbound.code()).as("unbind: %s", unbound.body()).isZero();

        Resp withoutBinding = post("/internal/knowledge/retrieve",
                Map.of("query", Fixtures.QUERY, "agentId", String.valueOf(AGENT_ID)),
                Map.of("X-Service-Token", SERVICE_TOKEN));
        assertThat(withoutBinding.code()).as("retrieve unbound: %s", withoutBinding.body()).isZero();
        assertThat(withoutBinding.data().path("returnedCount").asInt()).isZero();
    }

    @Test
    @DisplayName("混合维度：同一个 Agent 绑定 1024 库与 1536 库，检索不报错且两个库都命中")
    void mixedDimensionAgentScope() {
        AGENT_ID = createAgent("retrieval-mixed-" + System.nanoTime());
        String kb1024 = createKb("Mixed1024", StubModelCatalogConfig.ACTIVE_1024);
        createReadyTextDoc(kb1024, Fixtures.text1200());
        String kb1536 = createKb("Mixed1536", StubModelCatalogConfig.ACTIVE_1536);
        createReadyTextDoc(kb1536, Fixtures.text1200());

        Resp bound = put("/agents/" + AGENT_ID + "/knowledge-bases",
                Map.of("items", List.of(
                        Map.of("knowledgeBaseId", kb1024),
                        Map.of("knowledgeBaseId", kb1536))));
        assertThat(bound.code()).as("bind: %s", bound.body()).isZero();

        Resp resp = post("/internal/knowledge/retrieve",
                Map.of("query", Fixtures.QUERY, "agentId", String.valueOf(AGENT_ID)),
                Map.of("X-Service-Token", SERVICE_TOKEN));
        assertThat(resp.code()).as("retrieve mixed dims: %s", resp.body()).isZero();

        List<String> hitKbIds = new java.util.ArrayList<>();
        for (JsonNode hit : resp.data().path("hits")) {
            hitKbIds.add(hit.path("kbId").asText());
        }
        assertThat(hitKbIds).contains(kb1024, kb1536);
    }

    @Test
    @DisplayName("dimension mismatch surfaces as 44003 over HTTP 200")
    void dimensionMismatch() {
        String kbId = createKb("DimMismatch");
        createReadyTextDoc(kbId, Fixtures.text1200());

        Resp resp = post("/knowledge-bases/" + kbId + "/retrieve-test",
                Map.of("query", StubModelCatalogConfig.TRIGGER_DIM_MISMATCH));
        assertThat(resp.status()).isEqualTo(200);
        assertThat(resp.code()).isEqualTo(44003);
    }

    @Test
    @DisplayName("deleted documents are never retrieved")
    void deletedDocumentNotRetrieved() {
        String kbId = createKb("Deleted");
        String docId = createReadyTextDoc(kbId, Fixtures.text1200());
        assertThat(delete("/documents/" + docId).code()).isZero();

        Resp resp = post("/knowledge-bases/" + kbId + "/retrieve-test",
                Map.of("query", Fixtures.QUERY));
        assertThat(resp.code()).isZero();
        assertThat(resp.data().path("returnedCount").asInt()).isZero();
    }
}