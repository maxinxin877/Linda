package com.minicoze.server.auth.controller;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.minicoze.server.auth.service.UserService;
import com.minicoze.server.config.JwtProperties;
import com.minicoze.server.config.LoginRateLimitProperties;
import com.minicoze.server.security.CookieUtil;
import com.minicoze.server.security.JwtTokenProvider;
import com.minicoze.server.security.LoginRateLimiter;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/**
 * {@link AuthController#logout} 的吊销行为测试。
 *
 * <p>验收标准原文是「退出后失效」。只清 Cookie 达不到：被复制走的那张 access 在剩余
 * 有效期内照样能直接打接口。所以退出必须调 {@code revokeAllTokens}（tv 自增 + 清空
 * refresh_jti），由 {@code JwtAuthenticationFilter} 的逐请求 tv 比对把它立刻打死。
 *
 * <p>另一半同样重要：<b>认不出身份时退出必须照样成功</b>。本端点刻意留在免鉴权白名单
 * （要求鉴权会让 access 过期后的退出被拦成 401，两个 httpOnly Cookie 反而删不掉），
 * 因此任何解析失败都只能跳过吊销，不能抛错。
 */
class AuthControllerLogoutTest {

    private static final String SECRET = "minicoze-dev-only-secret-please-change-me-32bytes";
    private static final String OTHER_SECRET = "another-secret-key-not-the-one-this-server-uses-32b";
    private static final Long USER_ID = 9L;

    private AuthController controller;
    private JwtTokenProvider tokenProvider;
    private UserService userService;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        JwtProperties props = new JwtProperties();
        props.setSecret(SECRET);
        props.setIssuer("minicoze");
        props.setExpireSeconds(3600);

        tokenProvider = new JwtTokenProvider(props, "dev");
        userService = org.mockito.Mockito.mock(UserService.class);
        // 登出链路不走限流，用真实默认配置即可，无需 mock
        controller = new AuthController(tokenProvider, props, userService,
                new LoginRateLimiter(new LoginRateLimitProperties()), "dev");
        request = new MockHttpServletRequest("POST", "/api/auth/logout");
        response = new MockHttpServletResponse();
    }

    /** 正常签发的刷新令牌：登出时唯一能认出身份的来源（access 可能早已过期） */
    private void refreshCookie(long tokenVersion, String jti) {
        String token = tokenProvider.createRefreshToken(USER_ID, List.of("ROLE_USER"), tokenVersion, jti);
        request.setCookies(new jakarta.servlet.http.Cookie(CookieUtil.REFRESH_TOKEN_COOKIE, token));
    }

    /** 手工造令牌，用于伪造签名 / 已过期 / sub 非数字这三种「解析得过不去」的分支 */
    private String rawRefreshToken(String secret, String subject, Date expiration) {
        return Jwts.builder()
                .subject(subject)
                .issuer("minicoze")
                .claim("roles", List.of("ROLE_USER"))
                .claim("type", "refresh")
                .issuedAt(new Date(System.currentTimeMillis() - 3600_000))
                .expiration(expiration)
                .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256)
                .compact();
    }

    private void assertCookiesCleared() {
        var headers = response.getHeaders("Set-Cookie");
        assertEquals(2, headers.size(), "退出必须同时清掉 access_token 与 refresh_token");
        assertTrue(headers.stream().allMatch(h -> h.contains("Max-Age=0")), "清除 Cookie 必须 Max-Age=0");
        String joined = String.join(";", headers);
        assertTrue(joined.contains(CookieUtil.ACCESS_TOKEN_COOKIE + "="), "少了 access_token");
        assertTrue(joined.contains(CookieUtil.REFRESH_TOKEN_COOKIE + "="), "少了 refresh_token");
    }

    @Test
    @DisplayName("🔴 带有效刷新令牌退出 → 吊销全部令牌，而不只是清浏览器 Cookie")
    void revokesTokensOnLogout() {
        refreshCookie(1L, "jti-current");

        assertDoesNotThrow(() -> controller.logout(request, response));

        verify(userService).revokeAllTokens(USER_ID);
        assertCookiesCleared();
    }

    @Test
    @DisplayName("🔴 不带任何 Cookie 退出 → 不吊销，但必须照样清 Cookie 并成功")
    void succeedsWithoutCookie() {
        assertDoesNotThrow(() -> controller.logout(request, response));

        verify(userService, never()).revokeAllTokens(any());
        assertCookiesCleared();
    }

    @Test
    @DisplayName("伪造签名的令牌 → 跳过吊销、不报错（未鉴权端点不能被外人拿来做破坏）")
    void ignoresForgedToken() {
        request.setCookies(new jakarta.servlet.http.Cookie(
                CookieUtil.REFRESH_TOKEN_COOKIE,
                rawRefreshToken(OTHER_SECRET, USER_ID.toString(),
                        new Date(System.currentTimeMillis() + 3600_000))));

        assertDoesNotThrow(() -> controller.logout(request, response));

        verify(userService, never()).revokeAllTokens(any());
        assertCookiesCleared();
    }

    @Test
    @DisplayName("🔴 sub 非数字 → 跳过吊销、不报错（NumberFormatException 漏捕会兜成 50000）")
    void ignoresNonNumericSubject() {
        request.setCookies(new jakarta.servlet.http.Cookie(
                CookieUtil.REFRESH_TOKEN_COOKIE,
                rawRefreshToken(SECRET, "service:internal",
                        new Date(System.currentTimeMillis() + 3600_000))));

        assertDoesNotThrow(() -> controller.logout(request, response));

        verify(userService, never()).revokeAllTokens(any());
        assertCookiesCleared();
    }

    @Test
    @DisplayName("已过期的刷新令牌 → 跳过吊销、退出照样成功")
    void ignoresExpiredToken() {
        request.setCookies(new jakarta.servlet.http.Cookie(
                CookieUtil.REFRESH_TOKEN_COOKIE,
                rawRefreshToken(SECRET, USER_ID.toString(),
                        new Date(System.currentTimeMillis() - 1000))));

        assertDoesNotThrow(() -> controller.logout(request, response));

        verify(userService, never()).revokeAllTokens(any());
        assertCookiesCleared();
    }

    @Test
    @DisplayName("type=access 的令牌 → 不当作刷新令牌用，跳过吊销")
    void ignoresAccessTokenAsRefreshCredential() {
        request.setCookies(new jakarta.servlet.http.Cookie(
                CookieUtil.REFRESH_TOKEN_COOKIE,
                tokenProvider.createToken(USER_ID, List.of("ROLE_USER"), 1L)));

        assertDoesNotThrow(() -> controller.logout(request, response));

        verify(userService, never()).revokeAllTokens(any());
        assertCookiesCleared();
    }
}
