package com.minicoze.server.security;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;

/**
 * 当前登录用户的统一取值入口。
 *
 * <p>userId 从 SecurityContext 的 principal 位置取（String），
 * <b>不要</b>直接写 {@code Long.valueOf(auth.getName())}：转换失败会抛
 * {@code NumberFormatException} 被兜底成 50000，正确错误码应是 40100。
 * {@code getName()} 是 Spring Security 接口方法改不了，可读性只能在这层收敛。
 */
public final class CurrentUserHolder {

    private CurrentUserHolder() {
    }

    /**
     * 取当前登录用户 id。
     *
     * @throws BusinessException 未登录、principal 为空、或非用户通道（均40100）
     */
    public static Long requireUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        String principal = auth.getName();
        if (principal == null || principal.isBlank()) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "令牌缺少用户标识");
        }
        try {
            return Long.valueOf(principal);
        } catch (NumberFormatException ex) {
            // 命中内部服务身份：身份不合法，非服务器故障
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "当前请求不是用户身份");
        }
    }

    /** 是否为内部服务调用（供需要区分通道的场景） */
    public static boolean isInternalService() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && JwtAuthenticationFilter.SERVICE_PRINCIPAL.equals(auth.getName());
    }

    /** 当前用户名；未登录返回 null。<b>仅用于日志，不要用于业务判断</b> */
    public static String currentUsername() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return (auth == null || !auth.isAuthenticated()) ? null : auth.getName();
    }

    /** 当前请求是否由内部服务令牌认证。 */
    public static boolean isInternalService() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null
                && auth.isAuthenticated()
                && JwtAuthenticationFilter.SERVICE_PRINCIPAL.equals(auth.getName())
                && auth.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_INTERNAL_SERVICE".equals(authority.getAuthority()));
    }
}
