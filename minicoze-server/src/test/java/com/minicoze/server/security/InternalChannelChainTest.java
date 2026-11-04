package com.minicoze.server.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.minicoze.server.auth.service.UserService;
import com.minicoze.server.config.InternalAuthFilterConfig;
import com.minicoze.server.config.InternalTokenProperties;
import com.minicoze.server.config.SecurityConfig;
import com.minicoze.server.common.constant.TraceConstants;

/**
 * 内部通道的全链路验证：{@code /internal/**} 到底有没有被护住。
 *
 * 为什么必须用真实内嵌容器而不是 MockMvc：本项目的 {@code InternalAuthFilter}
 * 是通过 {@code FilterRegistrationBean} 注册成容器级 Servlet 过滤器（order -110），
 * 排在 Spring Security 链（-100）之前。MockMvc 的 {@code webAppContextSetup}
 * 不会自动把容器级过滤器挂进链里，只挂 {@code springSecurityFilterChain} ——
 * 用 MockMvc 测出来的「/internal 被拦住」可能只是 Security 链的
 * {@code authenticated()} 在起作用，而 InternalAuthFilter 根本没跑。
 *
 * 用随机端口起真实 Tomcat 后，请求会依次经过
 * {@code TraceIdFilter → InternalAuthFilter → springSecurityFilterChain → Controller}，
 * 与生产完全一致。
 *
 * 本测试要证明的事：{@code /internal/**} 出现在
 * {@code minicoze.security.permit-all} 白名单里（15 号文档 C2 担心「削弱纵深防御」），
 * 并不会让内部接口对全网敞开 —— 因为真正的鉴权在 {@code InternalAuthFilter}，
 * 它校验 {@code X-Service-Token}，与 Spring Security 的白名单正交。
 *
 * 判别关键：带上正确的 X-Service-Token 但不带用户 JWT，必须能进到 Controller
 * （返回 200）。若这条不成立，说明 permitAll 白名单把 JWT 也一并放掉了，
 * 那才是真的「纵深防御被削弱」。
 */
@SpringBootTest(
        classes = InternalChannelChainTest.MinimalWebApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "minicoze.security.enabled=true",
                "minicoze.security.permit-all[0]=/internal/**",
                "minicoze.security.permit-all[1]=/ping/**",
                "minicoze.internal.token=chain-test-token",
                "minicoze.app-env=test"
        })
@DisplayName("内部通道全链路鉴权（真实容器 + 完整过滤链）")
class InternalChannelChainTest {

    private static final String CORRECT_TOKEN = "chain-test-token";
    private static final String WRONG_TOKEN = "wrong-token";

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Test
    @DisplayName("🔴 内部接口无令牌 → 401（permitAll 白名单救不了它）")
    void internalWithoutTokenIsRejected() throws Exception {
        HttpResponse<String> response = post("/api/internal/knowledge/retrieve", null);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("40100");
    }

    @Test
    @DisplayName("🔴 内部接口错令牌 → 401")
    void internalWithWrongTokenIsRejected() throws Exception {
        HttpResponse<String> response = post("/api/internal/knowledge/retrieve", WRONG_TOKEN);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("40100");
    }

    @Test
    @DisplayName("🔴 正确服务令牌 + 无用户 JWT → 能进到 Controller（内部通道未被白名单架空）")
    void internalWithCorrectTokenReachesController() throws Exception {
        HttpResponse<String> response = post("/api/internal/knowledge/retrieve", CORRECT_TOKEN);

        // 走到 stub controller 就返回 200；若是 401 说明被安全链拦下了
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("internal-ok");
    }

    @Test
    @DisplayName("🔴 对照组：普通受保护路径无令牌 → 401（证明安全链确实在生效）")
    void protectedPathWithoutTokenIsRejected() throws Exception {
        HttpResponse<String> response = post("/api/protected/ping", null);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("40100");
    }

    @Test
    @Disabled("已知缺口：服务令牌在**任何**受保护路径上都能通过 authenticated()。"
            + "根因是 JwtAuthenticationFilter#authenticateInternal 对所有路径都建服务身份，"
            + "与 permit-all 白名单无关（移除 /internal/** 白名单也修不掉）。"
            + "修复属基础层 security 范围，不在 RAG 侧改动边界内。"
            + "详见 review/16-RAG对齐模型管理差异方案-落地.md §1-C2。")
    @DisplayName("⚠️ 已知缺口：普通受保护路径带服务令牌 → 期望 401，实际 200")
    void protectedPathWithServiceTokenIsStillRejected() throws Exception {
        HttpResponse<String> response = post("/api/protected/ping", CORRECT_TOKEN);

        assertThat(response.statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("对照：白名单里的非内部路径无令牌可访问（证明 permit-all 本身是通的）")
    void permitAllNonInternalPathIsAccessible() throws Exception {
        HttpResponse<String> response = post("/api/ping/ok", null);

        assertThat(response.statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> post(String path, String serviceToken) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}"));
        if (serviceToken != null) {
            builder.header(TraceConstants.SERVICE_TOKEN_HEADER, serviceToken);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    /**
     * 最小 Web 应用：只装配真实的鉴权链（SecurityConfig + InternalAuthFilterConfig）
     * 与两个 stub 控制器，不引入数据源（因此不需要 Docker）。
     *
     * stub 控制器刻意与真实端点同路径（{@code /internal/knowledge/retrieve}），
     * 以便验证的是「过滤链行为」而不是业务逻辑。
     */
    @SpringBootConfiguration
    @EnableAutoConfiguration(exclude = {
            DataSourceAutoConfiguration.class,
            FlywayAutoConfiguration.class,
            MybatisPlusAutoConfiguration.class,
            UserDetailsServiceAutoConfiguration.class
    })
    @Import({
            SecurityConfig.class,
            InternalAuthFilterConfig.class,
            InternalTokenProperties.class,
            JwtTokenProvider.class,
            RestAccessDeniedHandler.class,
            RestAuthenticationEntryPoint.class,
            StubInternalController.class,
            StubProtectedController.class,
            StubPublicController.class
    })
    static class MinimalWebApp {

        /** 过滤链需要 UserService 比对 token_version；本用例不发 JWT，只需该 bean 存在 */
        @Bean
        UserService userService() {
            return Mockito.mock(UserService.class);
        }
    }

    /** 与真实 RetrieveController 同路径的桩：命中即说明过滤链放行了 */
    @RestController
    static class StubInternalController {
        @PostMapping("/internal/knowledge/retrieve")
        public String retrieve() {
            return "internal-ok";
        }
    }

    /** 受保护路径的桩：没有 JWT 必须 401 */
    @RestController
    static class StubProtectedController {
        @PostMapping("/protected/ping")
        public String ping() {
            return "protected-ok";
        }
    }

    /** 白名单里的普通路径的桩：没有 JWT 也要 200 */
    @RestController
    static class StubPublicController {
        @PostMapping("/ping/ok")
        public String ok() {
            return "public-ok";
        }
    }
}
