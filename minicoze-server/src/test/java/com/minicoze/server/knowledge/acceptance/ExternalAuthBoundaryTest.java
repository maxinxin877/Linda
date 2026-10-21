package com.minicoze.server.knowledge.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.knowledge.support.RagIntegrationTestBase;
import com.minicoze.server.security.JwtTokenProvider;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * Auth boundary acceptance: external RAG paths must require JWT, and an internal
 * service token must never authenticate an external path. Internal paths keep
 * working through InternalAuthFilter only.
 */
@TestPropertySource(properties = {
        "minicoze.security.enabled=true"
})
@DisplayName("Stage 0/4 - external JWT vs internal service-token boundary")
class ExternalAuthBoundaryTest extends RagIntegrationTestBase {

    private static final String SERVICE_TOKEN = "test-internal-token-0123456789abcdef";

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Test
    @DisplayName("external path without JWT is 401; service token does not help")
    void externalRequiresJwt() {
        Resp anonymous = get("/knowledge-bases");
        assertThat(anonymous.status()).isEqualTo(401);
        assertThat(anonymous.code()).isEqualTo(40100);

        Resp withServiceToken = exchange(org.springframework.http.HttpMethod.GET,
                "/knowledge-bases", null, Map.of("X-Service-Token", SERVICE_TOKEN));
        assertThat(withServiceToken.status()).isEqualTo(401);
        assertThat(withServiceToken.code()).isEqualTo(40100);

        Resp internal = post("/internal/knowledge/retrieve",
                Map.of("query", "x", "kbIds", List.of()), Map.of("X-Service-Token", SERVICE_TOKEN));
        assertThat(internal.code()).isEqualTo(40000); // passed internal filter, failed validation
    }

    @Test
    @DisplayName("external path with a valid JWT succeeds")
    void externalWithJwt() {
        String token = jwtTokenProvider.createToken("tester", List.of("user"));
        Resp resp = exchange(org.springframework.http.HttpMethod.GET, "/knowledge-bases", null,
                Map.of("Authorization", "Bearer " + token));
        assertThat(resp.status()).isEqualTo(200);
        assertThat(resp.code()).isZero();
    }
}