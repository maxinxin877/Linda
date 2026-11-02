package com.minicoze.server.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import com.minicoze.server.config.InternalTokenProperties;
import com.minicoze.server.config.JwtProperties;

/**
 * {@link JwtAuthenticationFilter} 的<b>内部通道</b>认证分支测试。
 *
 * <p>只覆盖内部通道这部分 —— 用户 JWT 分支依赖 jjwt 签发，完整覆盖需另写
 * 「签发→解析」集成测试，此处不重复。
 *
 * <p>🔴 纯 Mockito/纯 Spring MVC Mock，<b>不连数据库</b>：用
 * {@code @SpringBootTest} 会因本机 PG 凭据与 {@code application.yml} 默认值
 * 不一致而全挂（见 MEMORY 记录）。
 */
class JwtAuthenticationFilterInternalTest {

    private static final String REAL_TOKEN = "internal-token-for-test-32-bytes-min";
    private static final String WRONG_TOKEN = "wrong-token-value-but-same-length!!";

    private InternalTokenProperties internalProperties;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        internalProperties = new InternalTokenProperties();
        internalProperties.setToken(REAL_TOKEN);
        request = new MockHttpServletRequest("POST", "/api/internal/knowledge/retrieve");
        response = new MockHttpServletResponse();
    }

    private JwtAuthenticationFilter newFilter() {
        // tokenProvider / userService 传 null：内部通道分支不碰它们，
        // 若代码有误会 NPE 从而被测试暴露
        return new JwtAuthenticationFilter(null, new JwtProperties(), internalProperties, null);
    }

    @Test
    @DisplayName("携带正确的 X-Service-Token → 建立服务身份")
    void shouldAuthenticateWithCorrectServiceToken() throws Exception {
        request.addHeader("X-Service-Token", REAL_TOKEN);

        newFilter().doFilter(request, response, (req, res) -> { });

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertNotNull(auth, "应建立认证上下文");
        assertTrue(auth.isAuthenticated(), "应标记为已认证");
        assertEquals(JwtAuthenticationFilter.SERVICE_PRINCIPAL, auth.getPrincipal(),
                "principal 应为服务标识，而非任何用户");
    }

    @Test
    @DisplayName("服务身份只给 ROLE_INTERNAL_SERVICE，不带用户角色")
    void shouldGrantOnlyServiceRole() throws Exception {
        request.addHeader("X-Service-Token", REAL_TOKEN);

        newFilter().doFilter(request, response, (req, res) -> { });

        var authorities = SecurityContextHolder.getContext().getAuthentication().getAuthorities();
        assertEquals(1, authorities.size(), "只应有一个权限");
        assertEquals("ROLE_INTERNAL_SERVICE", authorities.iterator().next().getAuthority());
    }

    @Test
    @DisplayName("令牌错误 → 不建立认证上下文（由 Security 链返回 401）")
    void shouldNotAuthenticateWithWrongToken() throws Exception {
        request.addHeader("X-Service-Token", WRONG_TOKEN);

        newFilter().doFilter(request, response, (req, res) -> { });

        assertNull(SecurityContextHolder.getContext().getAuthentication(),
                "错误令牌绝不能建立认证上下文");
    }

    @Test
    @DisplayName("未携带令牌 → 不建立认证上下文")
    void shouldNotAuthenticateWithoutToken() throws Exception {
        newFilter().doFilter(request, response, (req, res) -> { });

        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    @DisplayName("🔴 内部令牌未配置时一律拒绝（绝不降级放行）")
    void shouldRejectWhenTokenNotConfigured() throws Exception {
        internalProperties.setToken(null);   // 模拟未配置
        request.addHeader("X-Service-Token", REAL_TOKEN);

        newFilter().doFilter(request, response, (req, res) -> { });

        assertNull(SecurityContextHolder.getContext().getAuthentication(),
                "未配置内部令牌时必须拒绝，不能放行");
    }

    @Test
    @DisplayName("内部令牌 + 用户 JWT 并存时，优先按服务身份（防绕过）")
    void internalTokenShouldTakePrecedenceOverUserJwt() throws Exception {
        request.addHeader("X-Service-Token", REAL_TOKEN);
        // 同时带一个非法 Bearer 令牌：若实现错误地先走用户分支，会因解析失败而清空上下文
        request.addHeader("Authorization", "Bearer not-a-valid-jwt");

        newFilter().doFilter(request, response, (req, res) -> { });

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertNotNull(auth, "内部令牌有效时应建立服务身份，不被用户令牌分支干扰");
        assertEquals(JwtAuthenticationFilter.SERVICE_PRINCIPAL, auth.getPrincipal());
    }

    @Test
    @DisplayName("SERVICE_PRINCIPAL 不可解析为 Long（防误用为用户身份）")
    void servicePrincipalShouldNotBeParsableAsLong() {
        // 该常量一旦被改成纯数字，内部调用就可能被业务代码当成 userId 使用
        assertTrue(JwtAuthenticationFilter.SERVICE_PRINCIPAL.contains(":"),
                "SERVICE_PRINCIPAL 必须包含不可解析字符，误用时立即暴露");
    }
}