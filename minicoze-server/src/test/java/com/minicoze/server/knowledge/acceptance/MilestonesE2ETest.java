package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.knowledge.support.Fixtures;
import com.minicoze.server.knowledge.support.RagIntegrationTestBase;
import com.minicoze.server.knowledge.support.TestFileServer;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * End-to-end milestones M1-M4 from specs/rag-kb/01-build-plan.md.
 */
@DisplayName("Milestones M1-M4 end-to-end")
class MilestonesE2ETest extends RagIntegrationTestBase {

    private static final String SERVICE_TOKEN = "test-internal-token-0123456789abcdef";
    private static final long AGENT_ID = 970000000000000001L;

    @Test
    @DisplayName("M1-M4: KB lifecycle, PDF ingest, retrieval with trace, bind/unbind/rebind")
    void milestones() {
        // ---------- M1: create -> list -> detail -> rename -> delete ----------
        String m1 = createKb("M1-KB");
        assertThat(get("/knowledge-bases").data().path("total").asLong()).isEqualTo(1);
        assertThat(get("/knowledge-bases/" + m1).data().path("name").asText()).isEqualTo("M1-KB");
        assertThat(put("/knowledge-bases/" + m1, Map.of("name", "M1-KB-renamed")).code()).isZero();
        assertThat(get("/knowledge-bases/" + m1).data().path("name").asText()).isEqualTo("M1-KB-renamed");
        assertThat(delete("/knowledge-bases/" + m1).code()).isZero();
        assertThat(get("/knowledge-bases/" + m1).code()).isEqualTo(44001);

        // ---------- M2: create -> upload PDF -> poll READY -> chunks ----------
        String m2 = createKb("M2-KB");
        String pdfUrl = TestFileServer.serve("policy.pdf", Fixtures.pdfWithKeywords());
        Resp registered = post("/knowledge-bases/" + m2 + "/documents", Map.of(
                "fileId", "1900000000000000001",
                "fileName", "policy.pdf",
                "fileUrl", pdfUrl));
        assertThat(registered.code()).isZero();
        String pdfDocId = registered.data().path("docId").asText();

        JsonNode ready = awaitDocStatus(pdfDocId, "READY", "FAILED");
        assertThat(ready.path("status").asText()).isEqualTo("READY");
        assertThat(ready.path("pageCount").asInt()).isEqualTo(1);
        assertThat(ready.path("totalChunks").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(ready.path("progress").path("embeddedChunks").asLong())
                .isEqualTo(ready.path("totalChunks").asLong());

        Resp chunks = get("/documents/" + pdfDocId + "/chunks");
        assertThat(chunks.data().path("total").asLong()).isGreaterThanOrEqualTo(1);

        // ---------- M3: retrieve-test hit; internal retrieve with agent + conversation + trace ----------
        Resp testHit = post("/knowledge-bases/" + m2 + "/retrieve-test",
                Map.of("query", Fixtures.QUERY, "topK", 5, "minScore", 0.7));
        assertThat(testHit.code()).isZero();
        assertThat(testHit.data().path("returnedCount").asInt()).isGreaterThanOrEqualTo(1);

        String traceId = "aaaabbbbccccddddeeeeffff00001111";
        Resp bound = put("/agents/" + AGENT_ID + "/knowledge-bases",
                Map.of("items", List.of(Map.of("knowledgeBaseId", m2))));
        assertThat(bound.code()).isZero();

        Resp agentHit = post("/internal/knowledge/retrieve",
                Map.of("query", Fixtures.QUERY, "agentId", String.valueOf(AGENT_ID), "conversationId", "424242"),
                Map.of("X-Service-Token", SERVICE_TOKEN, "X-Trace-Id", traceId));
        assertThat(agentHit.code()).isZero();
        assertThat(agentHit.data().path("returnedCount").asInt()).isGreaterThanOrEqualTo(1);

        Map<String, Object> trace = jdbc.queryForMap(
                "SELECT trace_id, conversation_id, agent_id, returned_count, top1_score "
                        + "FROM retrieve_trace WHERE trace_id = ?", traceId);
        assertThat(String.valueOf(trace.get("conversation_id"))).isEqualTo("424242");
        assertThat(trace.get("agent_id")).isEqualTo(AGENT_ID);
        assertThat(((Number) trace.get("returned_count")).intValue()).isGreaterThanOrEqualTo(1);
        assertThat(trace.get("top1_score")).isNotNull();

        // ---------- M4: bind -> hit; unbind -> miss; rebind -> hit ----------
        assertThat(internalHitCount()).isGreaterThanOrEqualTo(1);

        assertThat(delete("/agents/" + AGENT_ID + "/knowledge-bases/" + m2).code()).isZero();
        assertThat(internalHitCount()).isZero();

        assertThat(post("/agents/" + AGENT_ID + "/knowledge-bases",
                Map.of("knowledgeBaseId", m2)).code()).isZero();
        assertThat(internalHitCount()).isGreaterThanOrEqualTo(1);
    }

    private int internalHitCount() {
        Resp resp = post("/internal/knowledge/retrieve",
                Map.of("query", Fixtures.QUERY, "agentId", String.valueOf(AGENT_ID)),
                Map.of("X-Service-Token", SERVICE_TOKEN));
        assertThat(resp.code()).isZero();
        return resp.data().path("returnedCount").asInt();
    }
}