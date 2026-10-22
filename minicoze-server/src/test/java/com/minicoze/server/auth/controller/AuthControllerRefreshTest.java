package com.minicoze.server.auth.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.minicoze.server.auth.service.UserService;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.config.JwtProperties;
import com.minicoze.server.security.CookieUtil;
import com.minicoze.server.security.JwtTokenProvider;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/**
 * {@link AuthController#refresh} 的异常处理测试。
 *
 * <p>重点覆盖 {@code NumberFormatException}：{@code Long.valueOf(claims.getSubject())}
 * 在 sub 非数字时抛的是它而非 {@code JwtException}，漏捕会被兜底成 50000。
 */
class AuthControllerRefreshTest {

    private static final String SECRET = "minicoze-dev-only-secret-please-change-me-32bytes";

    private AuthController controller;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        JwtProperties props = new JwtProperties();
        props.setSecret(SECRET);
        props.setIssuer("minicoze");
        props.setExpireSeconds(3600);

        JwtTokenProvider tokenProvider = new JwtTokenProvider(props, "dev");
        UserService userService = org.mockito.Mockito.mock(UserService.class);

        controller = new AuthController(tokenProvider, props, userService, "dev");
        request = new MockHttpServletRequest("POST", "/api/auth/refresh");
        response = new MockHttpServletResponse();
    }

    /** 造一个 sub 非数字的 refresh 令牌（模拟内部服务身份） */
    private String tokenWithNonNumericSubject() {
        return Jwts.builder()
                .subject("service:internal")          // 关键：不是数字
                .issuer("minicoze")
                .claim("roles", List.of("ROLE_USER"))
                .claim("type", "refresh")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 3600_000))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)),
                        Jwts.SIG.HS256)
                .compact();
    }

    @Test
    @DisplayName("🔴 sub 非数字的 refresh 令牌 → 40100，不是 50000")
    void shouldReturn401WhenSubjectIsNotNumeric() {
        request.setCookies(new jakarta.servlet.http.Cookie(
                CookieUtil.REFRESH_TOKEN_COOKIE, tokenWithNonNumericSubject()));

        var ex = assertThrows(BusinessException.class, () -> controller.refresh(request, response));

        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), ex.getCode(),
                "sub 非数字属令牌无效，必须是 40100；若返回 50000 说明 NumberFormatException 漏捕");
    }

    @Test
    @DisplayName("sub 非数字时会清掉两个 Cookie")
    void shouldClearCookiesOnFailure() {
        request.setCookies(new jakarta.servlet.http.Cookie(
                CookieUtil.REFRESH_TOKEN_COOKIE, tokenWithNonNumericSubject()));

        assertThrows(BusinessException.class, () -> controller.refresh(request, response));

        var headers = response.getHeaders("Set-Cookie");
        assertEquals(2, headers.size(), "应同时清除 access_token 与 refresh_token");
        assertTrue(headers.get(0).contains("Max-Age=0"), "清除 Cookie 必须 Max-Age=0");
    }

    @Test
    @DisplayName("缺少 refresh Cookie → 40100")
    void shouldReturn401WhenCookieMissing() {
        var ex = assertThrows(BusinessException.class, () -> controller.refresh(request, response));
        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), ex.getCode());
    }
}