package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.knowledge.support.Fixtures;
import com.minicoze.server.knowledge.support.RagIntegrationTestBase;
import com.minicoze.server.knowledge.support.StubModelCatalogConfig;
import com.minicoze.server.knowledge.support.TestFileServer;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Stage 3 acceptance (review/11 2.6-2.10 / 2.16): upload -> READY state machine,
 * sha256 dedupe, parse failures, reparse, vector cleanup on delete.
 */
@DisplayName("Stage 3 - document ingest acceptance")
class DocumentIngestAcceptanceTest extends RagIntegrationTestBase {

    @Test
    @DisplayName("register returns UPLOADED instantly, then reaches READY with all vectors written")
    void registerThenReady() {
        String kbId = createKb("Ingest");
        String url = TestFileServer.serve("ready.txt", TestFileServer.utf8(Fixtures.text1200()));

        Resp registered = post("/knowledge-bases/" + kbId + "/documents", Map.of(
                "fileId", "1900000000000000001",
                "fileName", "ready.txt",
                "fileUrl", url));
        assertThat(registered.code()).isZero();
        assertThat(registered.data().path("status").asText()).isEqualTo("UPLOADED");
        String docId = registered.data().path("docId").asText();

        JsonNode status = awaitDocStatus(docId, "READY", "FAILED");
        assertThat(status.path("status").asText()).isEqualTo("READY");
        assertThat(status.path("totalChunks").asInt()).isEqualTo(3);
        assertThat(status.path("progress").path("embeddedChunks").asLong()).isEqualTo(3);
        assertThat(status.path("parsedChars").asLong()).isEqualTo(1200);
        assertThat(status.path("failedReason").isNull()).isTrue();
        assertThat(status.path("errorStage").isNull()).isTrue();

        Resp chunks = get("/documents/" + docId + "/chunks");
        assertThat(chunks.data().path("total").asLong()).isEqualTo(3);
        assertThat(chunks.data().path("list").get(0).path("content").asText()).hasSize(500);

        Resp docs = get("/knowledge-bases/" + kbId + "/documents?status=READY");
        assertThat(docs.data().path("total").asLong()).isEqualTo(1);
        assertThat(get("/knowledge-bases/" + kbId).data().path("documentCount").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("same file hash in same kb -> 44005 with the original docId, no second row")
    void duplicateFile() {
        String kbId = createKb("Dedupe");
        String url = TestFileServer.serve("dup.txt", TestFileServer.utf8(Fixtures.text1200()));

        Resp first = post("/knowledge-bases/" + kbId + "/documents", Map.of(
                "fileId", "1900000000000000001", "fileName", "a.txt", "fileUrl", url));
        assertThat(first.code()).isZero();
        String firstDocId = first.data().path("docId").asText();
        awaitDocStatus(firstDocId, "READY");

        Resp second = post("/knowledge-bases/" + kbId + "/documents", Map.of(
                "fileId", "1900000000000000002", "fileName", "b.txt", "fileUrl", url));
        assertThat(second.status()).isEqualTo(200);
        assertThat(second.code()).isEqualTo(44005);
        assertThat(second.data().path("docId").asText()).isEqualTo(firstDocId);

        assertThat(get("/knowledge-bases/" + kbId + "/documents").data().path("total").asLong()).isEqualTo(1);
    }

    @Test
    @DisplayName("docx is parsed by POI and reaches READY with vectors")
    void docxIsParsed() {
        String kbId = createKb("Docx");
        String url = TestFileServer.serve("policy.docx",
                Fixtures.docx(Fixtures.KEYWORD_TEXT + " Return policy details are documented here."));

        Resp registered = post("/knowledge-bases/" + kbId + "/documents", Map.of(
                "fileId", "1900000000000000001", "fileName", "policy.docx", "fileUrl", url));
        String docId = registered.data().path("docId").asText();

        JsonNode ready = awaitDocStatus(docId, "READY", "FAILED");
        assertThat(ready.path("status").asText()).as("docx should parse: %s", ready).isEqualTo("READY");
        assertThat(vectorCount(docId)).isGreaterThan(0);
    }

    @Test
    @DisplayName("corrupted docx fails at PARSING with a clear reason; reparse runs again cleanly")
    void brokenDocxFailsAndReparse() {
        String kbId = createKb("Reparse");
        // 带 zip 魔数但内容是坏的：登记时的魔数校验放行，POI 在解析阶段报错
        byte[] brokenDocx = new byte[]{'P', 'K', 3, 4, 'n', 'o', 't', ' ', 'a', ' ', 'd', 'o', 'c', 'x'};
        String url = TestFileServer.serve("old.docx", brokenDocx);

        Resp registered = post("/knowledge-bases/" + kbId + "/documents", Map.of(
                "fileId", "1900000000000000001", "fileName", "old.docx", "fileUrl", url));
        String docId = registered.data().path("docId").asText();

        JsonNode failed = awaitDocStatus(docId, "FAILED", "READY");
        assertThat(failed.path("status").asText()).isEqualTo("FAILED");
        assertThat(failed.path("errorStage").asText()).isEqualTo("PARSING");
        assertThat(failed.path("failedReason").asText()).contains("docx");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM knowledge_chunk WHERE document_id = ? AND deleted_at IS NULL",
                Long.class, Long.parseLong(docId))).isZero();

        Resp reparse = post("/documents/" + docId + "/reparse", Map.of());
        assertThat(reparse.code()).isZero();

        JsonNode failedAgain = awaitDocStatus(docId, "FAILED", "READY");
        assertThat(failedAgain.path("status").asText()).isEqualTo("FAILED");
        assertThat(failedAgain.path("errorStage").asText()).isEqualTo("PARSING");
    }

    @Test
    @DisplayName("reparse on a READY document is rejected with 44002")
    void reparseReadyRejected() {
        String kbId = createKb("ReadyReparse");
        String docId = createReadyTextDoc(kbId, Fixtures.text1200());

        Resp reparse = post("/documents/" + docId + "/reparse", Map.of());
        assertThat(reparse.status()).isEqualTo(200);
        assertThat(reparse.code()).isEqualTo(44002);
    }

    @Test
    @DisplayName("embedding failure -> FAILED at EMBEDDING, vectors cleaned, count untouched")
    void embedFailureCleansVectors() {
        String kbId = createKb("EmbedFail");
        String content = StubModelCatalogConfig.TRIGGER_EMBED_FAIL + Fixtures.text1200();
        String docId = registerTextDoc(kbId, "fail.txt", content);

        JsonNode failed = awaitDocStatus(docId, "FAILED", "READY");
        assertThat(failed.path("status").asText()).isEqualTo("FAILED");
        assertThat(failed.path("errorStage").asText()).isEqualTo("EMBEDDING");
        assertThat(failed.path("failedReason").asText()).isNotBlank();
        assertThat(vectorCount(docId)).isZero();
        assertThat(get("/knowledge-bases/" + kbId).data().path("documentCount").asInt()).isZero();
    }

    @Test
    @DisplayName("delete removes doc, chunks and vectors; second delete is idempotent")
    void deleteDocument() {
        String kbId = createKb("Delete");
        String docId = createReadyTextDoc(kbId, Fixtures.text1200());
        assertThat(vectorCount(docId)).isEqualTo(3);

        Resp deleted = delete("/documents/" + docId);
        assertThat(deleted.code()).isZero();
        assertThat(delete("/documents/" + docId).code()).isZero();

        Resp status = get("/documents/" + docId + "/index-status");
        assertThat(status.status()).isEqualTo(404);
        assertThat(status.code()).isEqualTo(40400);

        Resp chunks = get("/documents/" + docId + "/chunks");
        assertThat(chunks.status()).isEqualTo(404);
        assertThat(chunks.code()).isEqualTo(40400);

        assertThat(vectorCount(docId)).isZero();
        assertThat(get("/knowledge-bases/" + kbId + "/documents").data().path("total").asLong()).isZero();
        assertThat(get("/knowledge-bases/" + kbId).data().path("documentCount").asInt()).isZero();
    }

    @Test
    @DisplayName("registration guards: extension whitelist, chunk config, illegal status filter")
    void registrationGuards() {
        String kbId = createKb("Guards");
        String url = TestFileServer.serve("guard.bin", TestFileServer.utf8("x"));

        Resp png = post("/knowledge-bases/" + kbId + "/documents", Map.of(
                "fileId", "1900000000000000001", "fileName", "evil.png", "fileUrl", url));
        assertThat(png.code()).isEqualTo(40000);

        Resp noExtension = post("/knowledge-bases/" + kbId + "/documents", Map.of(
                "fileId", "1900000000000000001", "fileName", "noext", "fileUrl", url));
        assertThat(noExtension.code()).isEqualTo(40000);

        Resp badChunkConfig = post("/knowledge-bases/" + kbId + "/documents", Map.of(
                "fileId", "1900000000000000001",
                "fileName", "ok.txt",
                "fileUrl", url,
                "chunkConfig", Map.of("strategy", "default", "chunkSize", 300, "overlap", 50)));
        assertThat(badChunkConfig.code()).isEqualTo(40000);

        Resp badStatus = get("/knowledge-bases/" + kbId + "/documents?status=WEIRD");
        assertThat(badStatus.code()).isEqualTo(40000);
    }
}