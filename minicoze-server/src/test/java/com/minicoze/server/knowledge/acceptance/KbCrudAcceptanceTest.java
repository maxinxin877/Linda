package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.knowledge.support.RagIntegrationTestBase;
import com.minicoze.server.knowledge.support.StubModelCatalogConfig;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Stage 1 acceptance (review/11 2.1-2.5): KB CRUD, name dedupe, frozen embedding config,
 * paging envelope and cascade cleanup on delete.
 */
@DisplayName("Stage 1 - kb CRUD acceptance")
class KbCrudAcceptanceTest extends RagIntegrationTestBase {

    @Test
    @DisplayName("create -> detail -> list, embedding snapshot frozen at 1024")
    void createGetList() {
        Resp created = post("/knowledge-bases",
                Map.of("name", "Policy KB", "description", "refund policy", "embeddingModelId", "9001"));
        assertThat(created.code()).isZero();
        String kbId = created.data().path("kbId").asText();
        assertThat(kbId).containsOnlyDigits();
        assertThat(created.data().path("embeddingModel").asText()).isEqualTo("stub-embed-1024");
        assertThat(created.data().path("embeddingDim").asInt()).isEqualTo(1024);
        assertThat(created.data().path("status").asText()).isEqualTo("ACTIVE");
        assertThat(created.data().path("documentCount").asInt()).isZero();

        Resp detail = get("/knowledge-bases/" + kbId);
        assertThat(detail.code()).isZero();
        assertThat(detail.data().path("name").asText()).isEqualTo("Policy KB");

        Resp list = get("/knowledge-bases");
        assertThat(list.code()).isZero();
        assertThat(list.data().path("total").asLong()).isEqualTo(1);
        assertThat(list.data().path("list").isArray()).isTrue();
        assertThat(list.data().path("list").get(0).path("kbId").asText()).isEqualTo(kbId);
    }

    @Test
    @DisplayName("duplicate name is case-insensitive and trims whitespace (44004)")
    void duplicateName() {
        createKb("Policy KB");

        Resp sameCase = post("/knowledge-bases", Map.of("name", "policy kb", "embeddingModelId", "9001"));
        assertThat(sameCase.status()).isEqualTo(200);
        assertThat(sameCase.code()).isEqualTo(44004);

        Resp padded = post("/knowledge-bases", Map.of("name", "  POLICY KB  ", "embeddingModelId", "9001"));
        assertThat(padded.code()).isEqualTo(44004);
    }

    @Test
    @DisplayName("soft-deleted name can be reused and deleted kb is invisible")
    void deletedNameReusable() {
        String kbId = createKb("Reusable");
        Resp deleted = delete("/knowledge-bases/" + kbId);
        assertThat(deleted.code()).isZero();

        assertThat(get("/knowledge-bases/" + kbId).code()).isEqualTo(44001);
        assertThat(get("/knowledge-bases").data().path("total").asLong()).isZero();

        Resp recreated = post("/knowledge-bases", Map.of("name", "Reusable", "embeddingModelId", "9001"));
        assertThat(recreated.code()).isZero();
        assertThat(recreated.data().path("kbId").asText()).isNotEqualTo(kbId);
    }

    @Test
    @DisplayName("create validation: missing/illegal model, dim out of range, disabled, non-embedding")
    void createValidation() {
        Resp missingModel = post("/knowledge-bases", Map.of("name", "no-model"));
        assertThat(missingModel.status()).isEqualTo(200);
        assertThat(missingModel.code()).isEqualTo(40000);

        Resp badModelId = post("/knowledge-bases", Map.of("name", "bad-id", "embeddingModelId", "abc"));
        assertThat(badModelId.code()).isEqualTo(40000);

        // 1536 维现在合法（维度限制已放开）
        Resp dim1536 = post("/knowledge-bases",
                Map.of("name", "dim-1536", "embeddingModelId", StubModelCatalogConfig.ACTIVE_1536));
        assertThat(dim1536.code()).isZero();
        assertThat(dim1536.data().path("embeddingDim").asInt()).isEqualTo(1536);

        // 超过上限 2000 维的模型仍然拒绝建库
        Resp tooLargeDim = post("/knowledge-bases",
                Map.of("name", "dim-4096", "embeddingModelId", StubModelCatalogConfig.ACTIVE_4096));
        assertThat(tooLargeDim.code()).isEqualTo(40000);

        Resp chatModel = post("/knowledge-bases",
                Map.of("name", "chat-model", "embeddingModelId", StubModelCatalogConfig.CHAT_MODEL));
        assertThat(chatModel.code()).isEqualTo(40000);

        Resp disabledModel = post("/knowledge-bases",
                Map.of("name", "disabled-model", "embeddingModelId", StubModelCatalogConfig.DISABLED_1024));
        assertThat(disabledModel.code()).isEqualTo(44007);

        Resp unknownModel = post("/knowledge-bases",
                Map.of("name", "unknown-model", "embeddingModelId", StubModelCatalogConfig.UNKNOWN_MODEL));
        assertThat(unknownModel.status()).isEqualTo(404);
        assertThat(unknownModel.code()).isEqualTo(40401);

        Resp blankName = post("/knowledge-bases", Map.of("name", "   ", "embeddingModelId", "9001"));
        assertThat(blankName.code()).isEqualTo(40000);
    }

    @Test
    @DisplayName("update only allows name/description; rename conflict -> 44004; model/dim -> 40000")
    void updateRules() {
        String kbA = createKb("Alpha");
        String kbB = createKb("Beta");

        Resp conflict = put("/knowledge-bases/" + kbA, Map.of("name", "Beta"));
        assertThat(conflict.code()).isEqualTo(44004);

        Resp renamed = put("/knowledge-bases/" + kbA, Map.of("name", "Alpha-2", "description", "updated"));
        assertThat(renamed.code()).isZero();
        assertThat(renamed.data().path("name").asText()).isEqualTo("Alpha-2");
        assertThat(renamed.data().path("description").asText()).isEqualTo("updated");

        Resp changeDim = put("/knowledge-bases/" + kbA, Map.of("embeddingDim", 512));
        assertThat(changeDim.code()).isEqualTo(40000);

        Resp changeModelId = put("/knowledge-bases/" + kbA, Map.of("embeddingModelId", "9003"));
        assertThat(changeModelId.code()).isEqualTo(40000);

        Resp changeModel = put("/knowledge-bases/" + kbA, Map.of("embeddingModel", "other"));
        assertThat(changeModel.code()).isEqualTo(40000);

        assertThat(get("/knowledge-bases/" + kbB).data().path("name").asText()).isEqualTo("Beta");
    }

    @Test
    @DisplayName("paging envelope: total/page/pageSize/list and keyword filter")
    void paging() {
        createKb("Alpha-one");
        createKb("Alpha-two");
        createKb("Gamma");

        Resp page1 = get("/knowledge-bases?page=1&pageSize=2");
        assertThat(page1.data().path("total").asLong()).isEqualTo(3);
        assertThat(page1.data().path("page").asLong()).isEqualTo(1);
        assertThat(page1.data().path("pageSize").asLong()).isEqualTo(2);
        assertThat(page1.data().path("list").size()).isEqualTo(2);

        Resp page2 = get("/knowledge-bases?page=2&pageSize=2");
        assertThat(page2.data().path("list").size()).isEqualTo(1);

        Resp filtered = get("/knowledge-bases?keyword=Alpha");
        assertThat(filtered.data().path("total").asLong()).isEqualTo(2);

        assertThat(get("/knowledge-bases?page=0").code()).isEqualTo(40000);
        assertThat(get("/knowledge-bases?pageSize=101").code()).isEqualTo(40000);
    }

    @Test
    @DisplayName("delete cascades: kb/doc/chunk soft-deleted, vectors removed, binding left untouched")
    void deleteCascade() {
        String kbId = createKb("Cascade");
        long kbPk = Long.parseLong(kbId);
        long docId = 910000000000000001L;
        long chunkId = 920000000000000001L;
        long bindingId = 930000000000000001L;
        long agentId = 940000000000000001L;

        jdbc.update("INSERT INTO knowledge_document (id, kb_id, original_name, file_type, status) "
                + "VALUES (?, ?, 'a.txt', 'txt', 'READY')", docId, kbPk);
        jdbc.update("INSERT INTO knowledge_chunk (id, kb_id, document_id, chunk_ord, content) "
                + "VALUES (?, ?, ?, 0, 'return policy')", chunkId, kbPk, docId);
        jdbc.update("INSERT INTO chunk_vector (chunk_id, embedding) VALUES (?, CAST(? AS vector))",
                chunkId, vectorLiteral());
        ensureAgent(agentId, TEST_USER_ID);
        jdbc.update("INSERT INTO agent_kb_binding (id, agent_id, knowledge_base_id) VALUES (?, ?, ?)",
                bindingId, agentId, kbPk);

        Resp deleted = delete("/knowledge-bases/" + kbId);
        assertThat(deleted.code()).isZero();

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM knowledge_document WHERE id = ? AND deleted_at IS NOT NULL",
                Long.class, docId)).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM knowledge_chunk WHERE id = ? AND deleted_at IS NOT NULL",
                Long.class, chunkId)).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM chunk_vector WHERE chunk_id = ?", Long.class, chunkId)).isZero();
        // 绑定表归核心 A 所有，RAG 不写：删库不再级联软删绑定行。
        // 残留行不会被误用 —— 检索要求知识库自身 status = ACTIVE，库已删即不命中。
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM agent_kb_binding WHERE id = ? AND deleted_at IS NOT NULL",
                Long.class, bindingId)).isZero();

        assertThat(get("/knowledge-bases/" + kbId).code()).isEqualTo(44001);
        assertThat(delete("/knowledge-bases/" + kbId).code()).isEqualTo(44001);
    }

    private static String vectorLiteral() {
        StringBuilder sb = new StringBuilder(1024 * 4).append('[');
        for (int i = 0; i < 1024; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("0.0");
        }
        return sb.append(']').toString();
    }

}