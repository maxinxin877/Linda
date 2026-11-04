package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.knowledge.support.RagIntegrationTestBase;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Stage 0 acceptance (features/00-foundation.md): infrastructure verification.
 */
@DisplayName("Stage 0 - foundation acceptance")
class FoundationAcceptanceTest extends RagIntegrationTestBase {

    private static final Pattern HEX32 = Pattern.compile("^[0-9a-f]{32}$");

    @Test
    @DisplayName("health is up and a legal X-Trace-Id is echoed in body and header")
    void healthAndTraceEcho() {
        String traceId = newTraceId();
        Resp resp = exchange(org.springframework.http.HttpMethod.GET, "/health", null,
                Map.of("X-Trace-Id", traceId));

        assertThat(resp.status()).isEqualTo(200);
        assertThat(resp.code()).isZero();
        assertThat(resp.data().path("service").asText()).isEqualTo("minicoze-server");
        assertThat(resp.data().path("status").asText()).isEqualTo("up");
        assertThat(resp.body().path("traceId").asText()).isEqualTo(traceId);
        assertThat(resp.headers().getFirst("X-Trace-Id")).isEqualTo(traceId);
    }

    @Test
    @DisplayName("malformed trace id (UUID with dashes) is regenerated, request still succeeds")
    void malformedTraceRegenerated() {
        String bad = java.util.UUID.randomUUID().toString(); // has dashes -> illegal
        Resp resp = exchange(org.springframework.http.HttpMethod.GET, "/health", null,
                Map.of("X-Trace-Id", bad));

        assertThat(resp.status()).isEqualTo(200);
        String traceId = resp.body().path("traceId").asText();
        assertThat(traceId).isNotEqualTo(bad);
        assertThat(HEX32.matcher(traceId).matches()).isTrue();
    }

    @Test
    @DisplayName("error envelope + HTTP status mapping: 40000/44001 stay 200, 40400 is 404")
    void errorEnvelopeMapping() {
        Resp invalidPathId = get("/knowledge-bases/abc");
        assertThat(invalidPathId.status()).isEqualTo(200);
        assertThat(invalidPathId.code()).isEqualTo(40000);

        Resp missingKb = get("/knowledge-bases/123456789");
        assertThat(missingKb.status()).isEqualTo(200);
        assertThat(missingKb.code()).isEqualTo(44001);

        Resp missingDoc = get("/documents/123456789/index-status");
        assertThat(missingDoc.status()).isEqualTo(404);
        assertThat(missingDoc.code()).isEqualTo(40400);
    }

    @Test
    @DisplayName("internal retrieve rejects missing / wrong service token with 401 + 40100")
    void internalEndpointRequiresServiceToken() {
        Map<String, Object> body = Map.of("query", "ping", "kbIds", List.of("123456789"));

        Resp noToken = post("/internal/knowledge/retrieve", body);
        assertThat(noToken.status()).isEqualTo(401);
        assertThat(noToken.code()).isEqualTo(40100);

        Resp wrongToken = post("/internal/knowledge/retrieve", body,
                Map.of("X-Service-Token", "definitely-wrong"));
        assertThat(wrongToken.status()).isEqualTo(401);
        assertThat(wrongToken.code()).isEqualTo(40100);

        Resp goodToken = post("/internal/knowledge/retrieve", body,
                Map.of("X-Service-Token", "test-internal-token-0123456789abcdef"));
        assertThat(goodToken.status()).isEqualTo(200);
        assertThat(goodToken.code()).isEqualTo(44001); // passed the filter, failed business validation
    }

    @Test
    @DisplayName("Flyway history is all success and vector extension + 按维度 HNSW 表达式索引 exist")
    void flywayAndVectorInfrastructure() {
        List<Map<String, Object>> history = jdbc.queryForList(
                "SELECT version, success FROM flyway_schema_history WHERE version IS NOT NULL");
        assertThat(history).isNotEmpty();
        assertThat(history).allSatisfy(row -> assertThat(row.get("success")).isEqualTo(true));
        assertThat(history).anySatisfy(row -> assertThat(row.get("version")).isEqualTo("1.1"));
        assertThat(history).anySatisfy(row -> assertThat(row.get("version")).isEqualTo("1.1.1"));
        assertThat(history).anySatisfy(row -> assertThat(row.get("version")).isEqualTo("1.1.3"));

        Long vectorExtension = jdbc.queryForObject(
                "SELECT count(*) FROM pg_extension WHERE extname = 'vector'", Long.class);
        assertThat(vectorExtension).isEqualTo(1L);

        // 向量列已放开维度限制：embedding 是无维约束的 vector，并新增 dim 列
        String columnType = jdbc.queryForObject(
                "SELECT format_type(a.atttypid, a.atttypmod) FROM pg_attribute a "
                        + "JOIN pg_class c ON c.oid = a.attrelid "
                        + "WHERE c.relname = 'chunk_vector' AND a.attname = 'embedding'",
                String.class);
        assertThat(columnType).isEqualTo("vector");

        Long dimColumn = jdbc.queryForObject(
                "SELECT count(*) FROM information_schema.columns "
                        + "WHERE table_name = 'chunk_vector' AND column_name = 'dim' "
                        + "AND data_type = 'integer'",
                Long.class);
        assertThat(dimColumn).isEqualTo(1L);

        // 旧的固定维度索引已删除，改为按维度的表达式部分索引
        Long legacyIndex = jdbc.queryForObject(
                "SELECT count(*) FROM pg_indexes WHERE tablename = 'chunk_vector' AND indexname = 'idx_cv_hnsw'",
                Long.class);
        assertThat(legacyIndex).isZero();

        String indexDef = jdbc.queryForObject(
                "SELECT indexdef FROM pg_indexes WHERE tablename = 'chunk_vector' AND indexname = 'idx_cv_hnsw_d1024'",
                String.class);
        assertThat(indexDef).contains("USING hnsw")
                .contains("vector(1024)")
                .contains("vector_cosine_ops")
                .contains("dim = 1024");
    }
}