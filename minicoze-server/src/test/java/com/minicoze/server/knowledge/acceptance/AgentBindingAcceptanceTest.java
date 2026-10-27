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
 * Stage 5 acceptance (review/11 2.13-2.15 / review/14): binding replace/incremental,
 * management/runtime views, unbind semantics, revive, and retrieval integration.
 */
@DisplayName("Stage 5 - agent binding acceptance")
class AgentBindingAcceptanceTest extends RagIntegrationTestBase {

    private static final long AGENT_ID = 960000000000000001L;

    @Test
    @DisplayName("PUT replaces all; management shows validity, runtime only enabled+valid")
    void replaceAndViews() {
        String kb1 = createKb("Bind-One");
        String kb2 = createKb("Bind-Two");

        Resp saved = put("/agents/" + AGENT_ID + "/knowledge-bases", Map.of("items", List.of(
                Map.of("knowledgeBaseId", Long.parseLong(kb1)),
                Map.of("knowledgeBaseId", Long.parseLong(kb2), "enabled", false,
                        "topK", 7, "scoreThreshold", 0.8))));
        assertThat(saved.code()).isZero();
        assertThat(saved.data().path("saved").asInt()).isEqualTo(2);

        Resp management = get("/agents/" + AGENT_ID + "/knowledge-bases?mode=management");
        assertThat(management.code()).isZero();
        assertThat(management.data().size()).isEqualTo(2);
        JsonNode first = management.data().get(0);
        assertThat(first.path("kbName").asText()).isEqualTo("Bind-One");
        assertThat(first.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(first.path("deleted").asBoolean()).isFalse();
        assertThat(first.path("invalidReason").isNull()).isTrue();
        JsonNode second = management.data().get(1);
        assertThat(second.path("enabled").asBoolean()).isFalse();
        assertThat(second.path("topK").asInt()).isEqualTo(7);
        assertThat(second.path("scoreThreshold").asDouble()).isEqualTo(0.8);

        Resp runtime = get("/agents/" + AGENT_ID + "/knowledge-bases?mode=runtime");
        assertThat(runtime.code()).isZero();
        assertThat(runtime.data().size()).isEqualTo(1);
        assertThat(runtime.data().get(0).path("knowledgeBaseId").asLong())
                .isEqualTo(Long.parseLong(kb1));
        assertThat(runtime.data().get(0).path("kbName").isNull()).isTrue();
    }

    @Test
    @DisplayName("PUT with empty items clears every binding")
    void emptyItemsClear() {
        String kbId = createKb("Clear");
        put("/agents/" + AGENT_ID + "/knowledge-bases",
                Map.of("items", List.of(Map.of("knowledgeBaseId", Long.parseLong(kbId)))));

        Resp cleared = put("/agents/" + AGENT_ID + "/knowledge-bases", Map.of("items", List.of()));
        assertThat(cleared.code()).isZero();
        assertThat(cleared.data().path("saved").asInt()).isZero();
        assertThat(get("/agents/" + AGENT_ID + "/knowledge-bases").data().size()).isZero();
    }

    @Test
    @DisplayName("unbind is idempotent and takes effect in retrieval immediately")
    void unbindIdempotentAndEffective() {
        String kbId = createKb("Unbind");
        createReadyTextDoc(kbId, Fixtures.text1200());

        assertThat(post("/agents/" + AGENT_ID + "/knowledge-bases",
                Map.of("knowledgeBaseId", Long.parseLong(kbId))).code()).isZero();
        assertThat(internalRetrieveCount()).isGreaterThanOrEqualTo(1);

        assertThat(delete("/agents/" + AGENT_ID + "/knowledge-bases/" + kbId).code()).isZero();
        assertThat(delete("/agents/" + AGENT_ID + "/knowledge-bases/" + kbId).code()).isZero();
        assertThat(get("/agents/" + AGENT_ID + "/knowledge-bases").data().size()).isZero();
        assertThat(internalRetrieveCount()).isZero();
    }

    @Test
    @DisplayName("rebinding revives the same row (no duplicate active bindings) and hits again")
    void rebindRevivesSingleRow() {
        String kbId = createKb("Rebind");
        createReadyTextDoc(kbId, Fixtures.text1200());
        long kbPk = Long.parseLong(kbId);

        post("/agents/" + AGENT_ID + "/knowledge-bases", Map.of("knowledgeBaseId", kbPk));
        delete("/agents/" + AGENT_ID + "/knowledge-bases/" + kbId);
        Resp rebound = post("/agents/" + AGENT_ID + "/knowledge-bases",
                Map.of("knowledgeBaseId", kbPk));
        assertThat(rebound.code()).isZero();

        assertThat(activeBindingRows(AGENT_ID, kbPk)).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM agent_kb_binding WHERE agent_id = ? AND knowledge_base_id = ?",
                Long.class, AGENT_ID, kbPk)).isEqualTo(1L);
        assertThat(internalRetrieveCount()).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("binding unknown or DISABLED kb is rejected with 44001")
    void bindValidation() {
        Resp unknown = put("/agents/" + AGENT_ID + "/knowledge-bases",
                Map.of("items", List.of(Map.of("knowledgeBaseId", 123456789L))));
        assertThat(unknown.status()).isEqualTo(200);
        assertThat(unknown.code()).isEqualTo(44001);

        String disabledKb = createKb("DisabledBind");
        jdbc.update("UPDATE knowledge_base SET status = 'DISABLED' WHERE id = ?",
                Long.parseLong(disabledKb));
        Resp disabled = post("/agents/" + AGENT_ID + "/knowledge-bases",
                Map.of("knowledgeBaseId", Long.parseLong(disabledKb)));
        assertThat(disabled.code()).isEqualTo(44001);
    }

    @Test
    @DisplayName("kb disabled after binding: management flags it, runtime skips it, retrieval degrades to 0 hits")
    void disabledAfterBinding() {
        String kbId = createKb("LaterDisabled");
        long kbPk = Long.parseLong(kbId);
        post("/agents/" + AGENT_ID + "/knowledge-bases", Map.of("knowledgeBaseId", kbPk));

        jdbc.update("UPDATE knowledge_base SET status = 'DISABLED' WHERE id = ?", kbPk);

        Resp management = get("/agents/" + AGENT_ID + "/knowledge-bases?mode=management");
        assertThat(management.data().size()).isEqualTo(1);
        assertThat(management.data().get(0).path("status").asText()).isEqualTo("DISABLED");
        assertThat(management.data().get(0).path("deleted").asBoolean()).isFalse();
        assertThat(management.data().get(0).path("invalidReason").asText())
                .isEqualTo("KNOWLEDGE_BASE_DISABLED");

        assertThat(get("/agents/" + AGENT_ID + "/knowledge-bases?mode=runtime").data().size()).isZero();
        assertThat(internalRetrieveCount()).isZero();
    }

    @Test
    @DisplayName("deleting the kb unwinds its bindings; retrieval through the agent yields 0 hits")
    void deleteKbUnwindsBinding() {
        String kbId = createKb("DeletedBinding");
        long kbPk = Long.parseLong(kbId);
        post("/agents/" + AGENT_ID + "/knowledge-bases", Map.of("knowledgeBaseId", kbPk));

        assertThat(delete("/knowledge-bases/" + kbId).code()).isZero();

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM agent_kb_binding WHERE agent_id = ? AND knowledge_base_id = ? "
                        + "AND deleted_at IS NULL", Long.class, AGENT_ID, kbPk)).isZero();
        assertThat(get("/agents/" + AGENT_ID + "/knowledge-bases").data().size()).isZero();
        assertThat(get("/agents/" + AGENT_ID + "/knowledge-bases?mode=runtime").data().size()).isZero();
        assertThat(internalRetrieveCount()).isZero();
    }

    @Test
    @DisplayName("PUT and POST are idempotent: same payload twice keeps exactly one active row")
    void idempotentSave() {
        String kbId = createKb("Idempotent");
        long kbPk = Long.parseLong(kbId);
        Map<String, Object> items = Map.of("items", List.of(Map.of("knowledgeBaseId", kbPk)));

        assertThat(put("/agents/" + AGENT_ID + "/knowledge-bases", items).code()).isZero();
        assertThat(put("/agents/" + AGENT_ID + "/knowledge-bases", items).code()).isZero();
        assertThat(post("/agents/" + AGENT_ID + "/knowledge-bases",
                Map.of("knowledgeBaseId", kbPk)).code()).isZero();

        assertThat(activeBindingRows(AGENT_ID, kbPk)).isEqualTo(1L);
        assertThat(get("/agents/" + AGENT_ID + "/knowledge-bases").data().size()).isEqualTo(1);
    }

    @Test
    @DisplayName("binding guards: invalid mode, missing knowledgeBaseId, topK out of range")
    void bindingGuards() {
        assertThat(get("/agents/" + AGENT_ID + "/knowledge-bases?mode=weird").code()).isEqualTo(40000);

        Resp missingKbId = put("/agents/" + AGENT_ID + "/knowledge-bases",
                Map.of("items", List.of(Map.of("enabled", true))));
        assertThat(missingKbId.code()).isEqualTo(40000);

        String kbId = createKb("TopKGuard");
        Resp badTopK = post("/agents/" + AGENT_ID + "/knowledge-bases",
                Map.of("knowledgeBaseId", Long.parseLong(kbId), "topK", 0));
        assertThat(badTopK.code()).isEqualTo(40000);
    }

    @Test
    @DisplayName("known risk: RAG does not check agent ownership - binding another user's agent id succeeds")
    void bindingForeignAgentIsNotBlockedByRag() {
        // 🔴 已知风险（跨模块）：RAG 侧没有 agent 归属模型（agent_trace 归核心 E），
        // 挂库时只能校验「知识库属于当前用户」，无法校验「agent 属于当前用户」。
        // 这条用例把现状锁住：一旦核心侧补上 agent 归属校验，这里必须同步改成期望 403。
        // 归属口径上 RAG 只认 created_by：绑定行的主人是挂库人，不是 agent 主人。
        Resp kbResp = post("/knowledge-bases",
                Map.of("name", "ForeignAgent", "embeddingModelId", StubModelCatalogConfig.ACTIVE_1024),
                asUser(9002L));
        assertThat(kbResp.code()).as("create kb: %s", kbResp.body()).isZero();
        String kbId = kbResp.data().path("kbId").asText();
        long kbPk = Long.parseLong(kbId);

        Resp bound = post("/agents/" + AGENT_ID + "/knowledge-bases",
                Map.of("knowledgeBaseId", kbPk), asUser(9002L));
        assertThat(bound.code()).as("bind to a foreign agent: %s", bound.body()).isZero();

        assertThat(jdbc.queryForObject(
                "SELECT created_by FROM agent_kb_binding WHERE agent_id = ? AND knowledge_base_id = ? "
                        + "AND deleted_at IS NULL", Long.class, AGENT_ID, kbPk)).isEqualTo(9002L);

        // 绑定行按 created_by 隔离：另一个用户在自己的通道里看不到这条绑定
        Resp othersView = get("/agents/" + AGENT_ID + "/knowledge-bases", asUser(9001L));
        assertThat(othersView.data().size()).isZero();
    }

    private int internalRetrieveCount() {
        Resp resp = post("/internal/knowledge/retrieve",
                Map.of("query", Fixtures.QUERY, "agentId", AGENT_ID),
                Map.of("X-Service-Token", "test-internal-token-0123456789abcdef"));
        assertThat(resp.code()).isZero();
        return resp.data().path("returnedCount").asInt();
    }
}