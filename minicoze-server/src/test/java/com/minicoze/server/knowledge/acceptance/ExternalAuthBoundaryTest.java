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
 * Auth boundary acceptance: external RAG paths must require JWT. Internal paths
 * keep working through InternalAuthFilter only.
 *
 * <p>注：{@code JwtAuthenticationFilter} 校验 X-Service-Token 时不限定路径，
 * 有效令牌在外部路径同样会被认证成服务身份（main 分支既有行为）。因此外部路径的
 * 身份校验落在业务层：需要 userId 的写操作由 {@code CurrentUserHolder.requireUserId()}
 * 拦截并返回 40100；只读列表不涉及 userId，服务令牌可正常返回 200。
 */
@TestPropertySource(properties = {
        "minicoze.security.enabled=true"
})
@DisplayName("Stage 0/4 - external JWT vs internal service-token boundary")
class ExternalAuthBoundaryTest extends RagIntegrationTestBase {

    private static final String SERVICE_TOKEN = "test-internal-token-0123456789abcdef";

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    /** 本用例要测匿名与服务令牌两种身份，不能由基类自动塞 JWT */
    @Override
    protected boolean autoAuth() {
        return false;
    }

    @Test
    @DisplayName("external path without JWT is 401")
    void externalRequiresJwt() {
        Resp anonymous = get("/knowledge-bases");
        assertThat(anonymous.status()).isEqualTo(401);
        assertThat(anonymous.code()).isEqualTo(40100);

        Resp internal = post("/internal/knowledge/retrieve",
                Map.of("query", "x", "kbIds", List.of()), Map.of("X-Service-Token", SERVICE_TOKEN));
        assertThat(internal.code()).isEqualTo(40000); // passed internal filter, failed validation
    }

    @Test
    @DisplayName("service token on external path: reads allowed, writes rejected 40100")
    void serviceTokenOnExternalPath() {
        Resp read = exchange(org.springframework.http.HttpMethod.GET,
                "/knowledge-bases", null, Map.of("X-Service-Token", SERVICE_TOKEN));
        assertThat(read.status()).isEqualTo(200);

        String kbId = createKbWithJwt("Service-token KB");
        Resp write = exchange(org.springframework.http.HttpMethod.DELETE,
                "/knowledge-bases/" + kbId, null, Map.of("X-Service-Token", SERVICE_TOKEN));
        assertThat(write.status()).isEqualTo(401);
        assertThat(write.code()).isEqualTo(40100);
    }

    @Test
    @DisplayName("external path with a valid JWT succeeds")
    void externalWithJwt() {
        Resp resp = exchange(org.springframework.http.HttpMethod.GET, "/knowledge-bases", null,
                Map.of("Authorization", "Bearer " + userToken()));
        assertThat(resp.status()).isEqualTo(200);
        assertThat(resp.code()).isZero();
    }

    private String userToken() {
        return jwtTokenProvider.createToken(9001L, List.of("user"), TEST_TOKEN_VERSION);
    }

    private String createKbWithJwt(String name) {
        Resp resp = exchange(org.springframework.http.HttpMethod.POST, "/knowledge-bases",
                Map.of("name", name, "embeddingModelId", "9001"),
                Map.of("Authorization", "Bearer " + userToken()));
        assertThat(resp.code()).as("create kb: %s", resp.body()).isZero();
        return resp.data().path("kbId").asText();
    }
}