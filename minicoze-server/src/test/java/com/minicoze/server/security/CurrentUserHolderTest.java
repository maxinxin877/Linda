package com.minicoze.server.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;

/**
 * {@link CurrentUserHolder} 测试。
 *
 * <p>重点覆盖<b>身份不合法时应返回 40100 而非冒泡成 50000</b> ——
 * 这是本类存在的根本理由。
 */
class CurrentUserHolderTest {

    @BeforeEach
    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void authenticate(String principal) {
        var auth = new UsernamePasswordAuthenticationToken(
                principal, null, AuthorityUtils.createAuthorityList("ROLE_USER"));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    @DisplayName("已登录用户 → 返回解析后的 Long userId")
    void shouldReturnLongUserId() {
        authenticate("10086");
        assertEquals(10086L, CurrentUserHolder.requireUserId());
    }

    @Test
    @DisplayName("未登录 → 40100")
    void shouldRejectWhenNotAuthenticated() {
        var ex = assertThrows(BusinessException.class, CurrentUserHolder::requireUserId);
        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("匿名认证 → 40100")
    void shouldRejectAnonymous() {
        SecurityContextHolder.getContext().setAuthentication(
                new AnonymousAuthenticationToken("key", "anonymous",
                        AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));
        var ex = assertThrows(BusinessException.class, CurrentUserHolder::requireUserId);
        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("🔴 内部服务身份 → 40100，不是 50000")
    void shouldRejectInternalServiceWith401() {
        var auth = new UsernamePasswordAuthenticationToken(
                JwtAuthenticationFilter.SERVICE_PRINCIPAL, null,
                AuthorityUtils.createAuthorityList("ROLE_INTERNAL_SERVICE"));
        SecurityContextHolder.getContext().setAuthentication(auth);

        // 这条最关键：若漏了 NumberFormatException 的转换，
        // 会抛 NumberFormatException → 兜底 handler 返回 50000（服务器错误），语义完全错
        var ex = assertThrows(BusinessException.class, CurrentUserHolder::requireUserId);
        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), ex.getCode(),
                "内部服务身份应返回 40100 而非 50000");
    }

    @Test
    @DisplayName("principal 为空串 → 40100")
    void shouldRejectBlankPrincipal() {
        authenticate("   ");
        var ex = assertThrows(BusinessException.class, CurrentUserHolder::requireUserId);
        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("isInternalService 能识别内部调用")
    void shouldDetectInternalService() {
        assertFalse(CurrentUserHolder.isInternalService(), "未登录时不应判为内部调用");

        authenticate("10086");
        assertFalse(CurrentUserHolder.isInternalService(), "用户调用不应判为内部调用");

        var auth = new UsernamePasswordAuthenticationToken(
                JwtAuthenticationFilter.SERVICE_PRINCIPAL, null,
                AuthorityUtils.createAuthorityList("ROLE_INTERNAL_SERVICE"));
        SecurityContextHolder.getContext().setAuthentication(auth);
        assertTrue(CurrentUserHolder.isInternalService(), "内部令牌应被识别");
    }

    @Test
    @DisplayName("currentUsername 未登录返回 null")
    void currentUsernameShouldBeNullWhenNotLoggedIn() {
        assertNull(CurrentUserHolder.currentUsername());
    }
}