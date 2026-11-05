package com.minicoze.server.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import com.minicoze.server.auth.service.UserService;
import com.minicoze.server.config.InternalTokenProperties;
import com.minicoze.server.config.JwtProperties;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/**
 * {@link JwtAuthenticationFilter} 用户通道的<b>令牌版本比对</b>分支测试（审查报告 P2 3.3）。
 *
 * <p>覆盖「签名有效、也没过期，但库里 token_version 已经变了」这一类只能靠比对发现的失效，
 * 用的是真实 {@link JwtTokenProvider} 签发，不是伪造 claim。
 *
 * <p>🔴 不连数据库：UserService 用 Mockito 打桩。
 */
class JwtAuthenticationFilterTokenVersionTest {

    private static final String SECRET = "minicoze-dev-only-secret-please-change-me-32bytes";
    private static final Long USER_ID = 7L;

    private JwtTokenProvider tokenProvider;
    private UserService userService;
    private JwtAuthenticationFilter filter;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();

        JwtProperties props = new JwtProperties();
        props.setSecret(SECRET);
        props.setIssuer("minicoze");
        props.setExpireSeconds(3600);
        tokenProvider = new JwtTokenProvider(props, "dev");

        // 内部令牌不配置：请求没带 X-Service-Token，本就不该走内部通道
        InternalTokenProperties internal = new InternalTokenProperties();

        userService = mock(UserService.class);
        request = new MockHttpServletRequest("GET", "/api/auth/me");
        response = new MockHttpServletResponse();

        filter = new JwtAuthenticationFilter(tokenProvider, props, internal, userService);
    }

    /** 用真实的签发端造一个带 tv 声明的访问令牌，放到 access_token Cookie 里 */
    private void withAccessToken(long tokenVersion) {
        String token = tokenProvider.createToken(USER_ID, List.of("ROLE_USER"), tokenVersion);
        request.setCookies(new jakarta.servlet.http.Cookie(CookieUtil.ACCESS_TOKEN_COOKIE, token));
    }

    private void run() throws Exception {
        filter.doFilter(request, response, (req, res) -> { });
    }

    @Test
    @DisplayName("tv 与库里一致 → 正常建立用户身份")
    void authenticatesWhenTokenVersionMatches() throws Exception {
        withAccessToken(3L);
        when(userService.tokenVersionOf(USER_ID)).thenReturn(3L);

        run();

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertNotNull(auth, "版本一致时不应影响登录态");
        assertEquals(String.valueOf(USER_ID), auth.getPrincipal());
    }

    @Test
    @DisplayName("🔴 改密后库里版本已自增 → 签名有效、没过期的令牌也不再是身份")
    void rejectsTokenIssuedBeforePasswordChange() throws Exception {
        withAccessToken(3L);
        when(userService.tokenVersionOf(USER_ID)).thenReturn(4L);

        run();

        assertNull(SecurityContextHolder.getContext().getAuthentication(),
                "改密必须立即吊销旧访问令牌，否则攻击者手上那张还能用满 2 小时");
    }

    @Test
    @DisplayName("账号已不存在（查库返回 null）→ 不建立身份")
    void rejectsWhenUserGone() throws Exception {
        withAccessToken(0L);
        when(userService.tokenVersionOf(USER_ID)).thenReturn(null);

        run();

        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    @DisplayName("🔴 不带 tv 声明的历史令牌 → 一律判失效")
    void rejectsTokenWithoutVersionClaim() throws Exception {
        // 本次改造上线前签发的令牌没有 tv，宁可强制重新登录，也不能默认当成 0 放行
        String legacy = Jwts.builder()
                .subject(USER_ID.toString())
                .issuer("minicoze")
                .claim("roles", List.of("ROLE_USER"))
                .claim("type", "access")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 3600_000))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256)
                .compact();
        request.setCookies(new jakarta.servlet.http.Cookie(CookieUtil.ACCESS_TOKEN_COOKIE, legacy));

        run();

        assertNull(SecurityContextHolder.getContext().getAuthentication(),
                "缺少 tv 声明无法比对版本，必须按失效处理，不能凭「看起来没改过密」放行");
    }

    @Test
    @DisplayName("刷新令牌不能当访问令牌用（type 校验先于版本比对）")
    void rejectsRefreshTokenAsAccessToken() throws Exception {
        String refresh = tokenProvider.createRefreshToken(
                USER_ID, List.of("ROLE_USER"), 3L, "jti-value");
        request.setCookies(new jakarta.servlet.http.Cookie(CookieUtil.ACCESS_TOKEN_COOKIE, refresh));

        run();

        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }
}
