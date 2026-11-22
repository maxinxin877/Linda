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

        // 绑定表归核心 A 所有，RAG 侧无写入接口，测试直接造一行绑定
        insertBinding(AGENT_ID, Long.parseLong(kbId), TEST_USER_ID);

        Resp withBinding = post("/internal/knowledge/retrieve",
                Map.of("query", Fixtures.QUERY, "agentId", String.valueOf(AGENT_ID)),
                Map.of("X-Service-Token", SERVICE_TOKEN));
        assertThat(withBinding.code()).as("retrieve bound: %s", withBinding.body()).isZero();
        assertThat(withBinding.data().path("returnedCount").asInt()).isGreaterThanOrEqualTo(1);

        softDeleteBinding(AGENT_ID, Long.parseLong(kbId));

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

        insertBinding(AGENT_ID, Long.parseLong(kb1024), TEST_USER_ID);
        insertBinding(AGENT_ID, Long.parseLong(kb1536), TEST_USER_ID);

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

    // ---------------------------------------------------------------
    // C2：库级重建索引（reindex）
    // ---------------------------------------------------------------

    @Test
    @DisplayName("reindex 增量重建只补缺向量/维度不符的切片，不动健康的行")
    void 增量重建应只补缺向量的切片() {
        String kbId = createKb("ReindexIncremental");
        String docId = createReadyTextDoc(kbId, Fixtures.text1200());
        long before = vectorCount(docId);
        assertThat(before).isEqualTo(3L);

        List<Long> chunkIds = chunkIds(docId);
        assertThat(chunkIds).hasSize(3);
        Long missing = chunkIds.get(0);
        Long wrongDim = chunkIds.get(1);
        Long healthy = chunkIds.get(2);

        // 1) 缺向量：索引只写了一半
        jdbc.update("DELETE FROM chunk_vector WHERE chunk_id = ?", missing);
        assertThat(vectorCount(docId)).isEqualTo(2L);
        // 2) 维度与库不符：换了 embedding 模型但旧向量还在
        jdbc.update("UPDATE chunk_vector SET dim = 999 WHERE chunk_id = ?", wrongDim);
        // 3) 行在、维度对、内容被改坏：增量重建不认这种行，不该顺手改它
        //    维度必须还是 1024：chunk_vector 上有按 dim 建的表达式部分索引，
        //    维度对不上时 PG 会在写索引项时报「expected 1024 dimensions」
        String corrupted = "[" + "0.25,".repeat(1023) + "0.25]";
        jdbc.update("UPDATE chunk_vector SET embedding = CAST(? AS vector) WHERE chunk_id = ?",
                corrupted, healthy);

        Resp resp = post("/knowledge-bases/" + kbId + "/reindex", Map.of("force", false));
        assertThat(resp.code()).as("reindex: %s", resp.body()).isZero();
        assertThat(resp.data().path("processed").asInt()).isEqualTo(1);
        // 只重建了缺向量与维度不符的两个切片
        assertThat(resp.data().path("processedChunks").asInt()).isEqualTo(2);
        assertThat(resp.data().path("failed").asInt()).isZero();

        // 缺的补回来了，维度也修正回库维度
        assertThat(vectorCount(docId)).isEqualTo(before);
        assertThat(vectorDim(missing)).isEqualTo(1024);
        assertThat(vectorDim(wrongDim)).isEqualTo(1024);
        // 健康的行没被碰过（内容仍是那个被改坏的向量）
        assertThat(vectorText(healthy)).isEqualTo(corrupted);
        // 增量重建不动切片本身
        assertThat(chunkCount(docId)).isEqualTo(3L);
    }

    @Test
    @DisplayName("reindex force 重建先清后写：向量全部重建，检索结果不变")
    void force重建应先清后写() {
        String kbId = createKb("ReindexForce");
        String docId = createReadyTextDoc(kbId, Fixtures.text1200());
        long before = vectorCount(docId);
        assertThat(before).isEqualTo(3L);
        List<String> beforeVectors = vectorTexts(docId);
        List<String> beforeCreated = vectorCreatedAts(docId);

        Resp resp = post("/knowledge-bases/" + kbId + "/reindex", Map.of("force", true));
        assertThat(resp.code()).as("reindex: %s", resp.body()).isZero();
        assertThat(resp.data().path("processed").asInt()).isEqualTo(1);
        assertThat(resp.data().path("processedChunks").asInt()).isEqualTo(3);
        assertThat(resp.data().path("failed").asInt()).isZero();

        // 先清后写：行被物理删掉又重新插入（created_at 变了），内容与原来一致
        // （同一文本 + 同一模型 → 同一向量）
        assertThat(vectorCount(docId)).isEqualTo(before);
        assertThat(vectorTexts(docId)).isEqualTo(beforeVectors);
        assertThat(vectorCreatedAts(docId)).isNotEqualTo(beforeCreated);

        // 检索结果不变
        Resp search = post("/knowledge-bases/" + kbId + "/retrieve-test",
                Map.of("query", Fixtures.QUERY, "topK", 5, "minScore", 0.7));
        assertThat(search.code()).isZero();
        assertThat(search.data().path("returnedCount").asInt()).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("reindex 重切未确认时 READY 文档逐条失败 44002，且不动原切片")
    void 重切未确认应逐条失败() {
        String kbId = createKb("ReindexNoConfirm");
        String docId = createReadyTextDoc(kbId, Fixtures.text1200());

        Resp resp = post("/knowledge-bases/" + kbId + "/reindex",
                Map.of("chunkConfig", Map.of("strategy", "markdown")));
        assertThat(resp.code()).as("reindex: %s", resp.body()).isZero();
        assertThat(resp.data().path("failed").asInt()).isEqualTo(1);
        assertThat(resp.data().path("processed").asInt()).isZero();
        assertThat(resp.data().path("failedDocIds").get(0).asText()).isEqualTo(docId);
        JsonNode issue = resp.data().path("issues").get(0);
        assertThat(issue.path("stage").asText()).isEqualTo("FAIL");
        assertThat(issue.path("code").asInt()).isEqualTo(44002);

        // 未确认就不许动：原切片与文档状态都不变
        assertThat(chunkCount(docId)).isEqualTo(3L);
        assertThat(indexStatus(docId).path("status").asText()).isEqualTo("READY");
        assertThat(vectorCount(docId)).isEqualTo(3L);
    }

    @Test
    @DisplayName("reindex 重切确认后按新策略重切，文档回到 READY 且向量齐全")
    void 重切确认后应重建() {
        String kbId = createKb("ReindexRechunk");
        String docId = createReadyTextDoc(kbId, Fixtures.text1200());

        Resp resp = post("/knowledge-bases/" + kbId + "/reindex", Map.of(
                "chunkConfig", Map.of("strategy", "markdown"),
                "confirmOverwrite", true));
        assertThat(resp.code()).as("reindex: %s", resp.body()).isZero();
        assertThat(resp.data().path("processed").asInt()).isEqualTo(1);
        assertThat(resp.data().path("failed").asInt()).isZero();
        assertThat(indexStatus(docId).path("status").asText()).isEqualTo("READY");
        assertThat(vectorCount(docId)).isGreaterThan(0L);
        // 重切后的切片带着新的配置快照
        assertThat(docChunkStrategy(docId)).isEqualTo("markdown");
    }

    @Test
    @DisplayName("reindex 他人库返回 44001")
    void reindex他人库应拒绝() {
        String kbId = createKb("ReindexOwnership");
        createReadyTextDoc(kbId, Fixtures.text1200());

        Resp resp = post("/knowledge-bases/" + kbId + "/reindex",
                Map.of("force", true), asUser(9002L));
        assertThat(resp.code()).isEqualTo(44001);
    }

    // ---------------------------------------------------------------
    // C2 helpers
    // ---------------------------------------------------------------

    private List<Long> chunkIds(String docId) {
        return jdbc.queryForList(
                "SELECT c.id FROM knowledge_chunk c WHERE c.document_id = ? AND c.deleted_at IS NULL "
                        + "ORDER BY c.chunk_ord",
                Long.class, Long.parseLong(docId));
    }

    private long chunkCount(String docId) {
        Long count = jdbc.queryForObject(
                "SELECT count(*) FROM knowledge_chunk WHERE document_id = ? AND deleted_at IS NULL",
                Long.class, Long.parseLong(docId));
        return count == null ? 0L : count;
    }

    private List<String> vectorTexts(String docId) {
        return jdbc.queryForList(
                "SELECT cv.embedding::text FROM chunk_vector cv JOIN knowledge_chunk c ON c.id = cv.chunk_id "
                        + "WHERE c.document_id = ? ORDER BY c.chunk_ord",
                String.class, Long.parseLong(docId));
    }

    private List<String> vectorCreatedAts(String docId) {
        return jdbc.queryForList(
                "SELECT cv.created_at::text FROM chunk_vector cv JOIN knowledge_chunk c ON c.id = cv.chunk_id "
                        + "WHERE c.document_id = ? ORDER BY c.chunk_ord",
                String.class, Long.parseLong(docId));
    }

    private String vectorText(Long chunkId) {
        return jdbc.queryForObject(
                "SELECT embedding::text FROM chunk_vector WHERE chunk_id = ?",
                String.class, chunkId);
    }

    private Integer vectorDim(Long chunkId) {
        return jdbc.queryForObject(
                "SELECT dim FROM chunk_vector WHERE chunk_id = ?",
                Integer.class, chunkId);
    }

    private String docChunkStrategy(String docId) {
        return jdbc.queryForObject(
                "SELECT chunk_config->>'strategy' FROM knowledge_document WHERE id = ?",
                String.class, Long.parseLong(docId));
    }
}