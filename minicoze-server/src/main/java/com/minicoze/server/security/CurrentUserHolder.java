package com.minicoze.server.security;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;

/**
 * 当前登录用户的统一取值入口。
 *
 * userId 从 SecurityContext 的 principal 位置取（String），
 * 不要直接写 {@code Long.valueOf(auth.getName())}：转换失败会抛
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

    /**
     * 当前登录用户 id；没有登录身份时返回 null。
     *
     * <p>与 {@link #requireUserId()} 的分工：那个方法用于「必须有主」的业务入口，
     * 这个方法用于只做归因的旁路记录（插件调用流水里的 caller_user_id）——
     * 调度线程、内部服务通道也要能写流水，不能因为没有登录身份就让整条调用失败。
     *
     * <p>principal 不是数字（内部服务通道固定用服务名）时同样返回 null，不抛异常。
     */
    public static Long currentUserIdOrNull() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return null;
        }
        try {
            return Long.valueOf(auth.getName());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

/**
     * 当前用户名；未登录返回 null。仅用于日志，不要用于业务判断。
     *
     * 注意与 {@link #isInternalService()} 的分工：本方法只管「有没有登录身份」，
     * 不区分用户通道与内部服务通道。
     */
    public static String currentUsername() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return (auth == null || !auth.isAuthenticated()) ? null : auth.getName();
    }

    /**
     * 当前请求是否由内部服务令牌认证。
     *
     * 🔴 必须连 ROLE_INTERNAL_SERVICE 一起校验，不能只比对 principal 名字：
     * 内部通道允许携带 X-User-Id 冒充用户在进程内调用，仅凭名字判断会把
     * 「恰好同名的外部账号」也认成内部服务。
     */
    public static boolean isInternalService() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null
                && auth.isAuthenticated()
                && JwtAuthenticationFilter.SERVICE_PRINCIPAL.equals(auth.getName())
                && auth.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_INTERNAL_SERVICE".equals(authority.getAuthority()));
    }
}
