package com.minicoze.server.auth.controller;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.minicoze.server.auth.entity.User;
import com.minicoze.server.auth.service.UserService;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.config.JwtProperties;
import com.minicoze.server.config.LoginRateLimitProperties;
import com.minicoze.server.security.CookieUtil;
import com.minicoze.server.security.JwtTokenProvider;
import com.minicoze.server.security.LoginRateLimiter;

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
    private static final Long USER_ID = 9L;

    private AuthController controller;
    private JwtTokenProvider tokenProvider;
    private UserService userService;
    private LoginRateLimiter loginRateLimiter;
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
        // 刷新链路不走限流，用真实默认配置即可，无需 mock
        loginRateLimiter = new LoginRateLimiter(new LoginRateLimitProperties());

        controller = new AuthController(tokenProvider, props, userService, loginRateLimiter, "dev");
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

    /** 造一张 tv/jti 都可控的 refresh 令牌，用于模拟「改密前签发」和「已被轮换」 */
    private void refreshCookie(long tokenVersion, String jti) {
        String token = tokenProvider.createRefreshToken(USER_ID, List.of("ROLE_USER"), tokenVersion, jti);
        request.setCookies(new jakarta.servlet.http.Cookie(CookieUtil.REFRESH_TOKEN_COOKIE, token));
    }

    private User storedUser(long tokenVersion, String refreshJti) {
        User user = new User();
        user.setId(USER_ID);
        user.setUsername("tester@example.com");
        user.setTokenVersion(tokenVersion);
        user.setRefreshJti(refreshJti);
        return user;
    }

    @Test
    @DisplayName("🔴 改密后 tv 落后 → 40100 并清 Cookie（报告 P2 3.3）")
    void rejectsRefreshTokenIssuedBeforePasswordChange() {
        refreshCookie(3L, "jti-current");
        // 库里已经 +1，说明用户改过密
        when(userService.findById(USER_ID)).thenReturn(storedUser(4L, "jti-current"));

        var ex = assertThrows(BusinessException.class, () -> controller.refresh(request, response));

        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), ex.getCode());
        assertEquals(2, response.getHeaders("Set-Cookie").size(), "失效必须同时清掉两个 Cookie");
        verify(userService, never()).saveRefreshJti(any(), any());
        // 只有「重放」才升级为全量吊销；tv 落后是改密的正常后果，改密时已吊销过一次
        verify(userService, never()).revokeAllTokens(any());
    }

    @Test
    @DisplayName("🔴 旧刷新令牌重放（jti 已被轮换）→ 40100，绝不给它换出新令牌（报告 P2 3.7）")
    void rejectsReusedRefreshToken() {
        // 攻击者手上是被用过一次的旧令牌：tv 没变，但库里记的是别人那张
        refreshCookie(3L, "jti-stolen-replayed");
        when(userService.findById(USER_ID)).thenReturn(storedUser(3L, "jti-current"));

        var ex = assertThrows(BusinessException.class, () -> controller.refresh(request, response));

        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), ex.getCode(),
                "旧刷新令牌第二次使用必须作废，否则被窃的令牌 48 小时内能不断换新的");
        verify(userService, never()).saveRefreshJti(any(), any());
        // 重放说明令牌已有第二个持有者，只作废这一张不够：攻击者手上其他会话也得踢掉
        verify(userService).revokeAllTokens(USER_ID);
    }

    @Test
    @DisplayName("tv 与 jti 都匹配 → 刷新成功，并写入一张不同于旧值的新 jti")
    void rotatesJtiOnSuccessfulRefresh() {
        refreshCookie(3L, "jti-current");
        when(userService.findById(USER_ID)).thenReturn(storedUser(3L, "jti-current"));

        assertDoesNotThrow(() -> controller.refresh(request, response));

        ArgumentCaptor<String> jtiCaptor = ArgumentCaptor.forClass(String.class);
        verify(userService).saveRefreshJti(eq(USER_ID), jtiCaptor.capture());
        assertNotEquals("jti-current", jtiCaptor.getValue(), "轮换必须发新 jti");
        assertEquals(32, jtiCaptor.getValue().length(), "jti 是无横线 UUID");

        var cookies = response.getHeaders("Set-Cookie");
        assertEquals(2, cookies.size(), "刷新成功要重新下发 access 与 refresh");
        assertTrue(cookies.get(0).contains("Max-Age=3600"));
        // 正常刷新绝不能顺手吊销全部令牌，否则等于把自己刚发的新令牌也作废
        verify(userService, never()).revokeAllTokens(any());
    }
}