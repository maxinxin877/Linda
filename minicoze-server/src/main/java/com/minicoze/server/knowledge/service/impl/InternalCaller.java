package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.security.JwtAuthenticationFilter;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 内部服务通道判定（RAG 模块自持，不依赖 common 的 CurrentUserHolder）。
 *
 * <p>common 的 {@code CurrentUserHolder#isInternalService} 已被基础 D（模型管理）移除，
 * 本模块改为直接看 SecurityContext 的 principal，不再依赖那个方法，
 * 避免两侧对同一方法的存在与否产生耦合。
 */
public final class InternalCaller {

    private InternalCaller() {
    }

    /** 当前请求是否来自内部服务通道（X-Service-Token） */
    public static boolean isInternalService() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && JwtAuthenticationFilter.SERVICE_PRINCIPAL.equals(auth.getName());
    }
}
