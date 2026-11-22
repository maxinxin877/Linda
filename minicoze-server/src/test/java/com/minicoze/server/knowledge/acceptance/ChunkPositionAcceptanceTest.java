package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.knowledge.support.RagIntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 真数据库确认排序和软删口径，防止只在 Mockito 桩上通过。 */
@DisplayName("切片位置接口")
class ChunkPositionAcceptanceTest extends RagIntegrationTestBase {

    @Test
    void locateBeyondFirstHundredWithDeletedOrdGap() {
        String kbId = createKb("Position");
        String docId = createReadyTextDoc(kbId, "定位测试内容。".repeat(100));
        long documentId = Long.parseLong(docId);
        long libraryId = Long.parseLong(kbId);

        jdbc.update("DELETE FROM chunk_vector WHERE chunk_id IN "
                + "(SELECT id FROM knowledge_chunk WHERE document_id = ?)", documentId);
        jdbc.update("DELETE FROM knowledge_chunk WHERE document_id = ?", documentId);
        for (int ord = 0; ord < 120; ord++) {
            jdbc.update("INSERT INTO knowledge_chunk "
                            + "(id, kb_id, document_id, chunk_ord, content, char_count, enabled, created_at, updated_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, true, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                    730000L + ord, libraryId, documentId, ord, "切片 " + ord, 5);
        }
        jdbc.update("UPDATE knowledge_chunk SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", 730000L);
        jdbc.update("UPDATE knowledge_chunk SET enabled = false WHERE id = ?", 730020L);

        String url = "/documents/" + docId + "/chunks/730100/position?pageSize=10";
        Resp position = get(url);
        assertThat(position.code()).isZero();
        assertThat(position.data().path("page").asInt()).isEqualTo(10);
        assertThat(position.data().path("chunkOrd").asInt()).isEqualTo(100);

        Resp page = get("/documents/" + docId + "/chunks?page=10&pageSize=10");
        assertThat(page.code()).isZero();
        assertThat(page.data().path("list").toString()).contains("730100");

        Resp lastPosition = get("/documents/" + docId + "/chunks/730119/position?pageSize=10");
        assertThat(lastPosition.code()).isZero();
        assertThat(lastPosition.data().path("page").asInt()).isEqualTo(12);
        Resp lastPage = get("/documents/" + docId + "/chunks?page=12&pageSize=10");
        assertThat(lastPage.data().path("list").toString()).contains("730119");

        assertThat(get("/documents/" + docId + "/chunks/730000/position?pageSize=10").code())
                .isEqualTo(40400);
        assertThat(get(url, asUser(9002L)).code()).isEqualTo(40400);
    }
}
