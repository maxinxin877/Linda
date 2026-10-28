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

    /**
     * 是否为内部服务调用（供需要区分通道的场景）。
     *
     * <p>📌 2026-10-28 恢复：基础 D（陈睿 7396818）删掉了本方法，但
     * {@link CurrentUserHolderTest#shouldDetectInternalService()} 仍在调用它，
     * 导致该分支 {@code test-compile} 直接失败（生产代码无人引用 ≠ 测试无人引用）。
     * 恢复而非删测试：本方法语义明确、成本极低，且「区分内部通道与用户通道」
     * 是后续 Agent 引用校验 / 内部接口鉴权都要用的能力，删掉将来还得加回来。
     */
    public static boolean isInternalService() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && JwtAuthenticationFilter.SERVICE_PRINCIPAL.equals(auth.getName());
    }

    /** 当前用户名；未登录返回 null。<b>仅用于日志，不要用于业务判断</b> */
    public static String currentUsername() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return (auth == null || !auth.isAuthenticated()) ? null : auth.getName();
    }
}