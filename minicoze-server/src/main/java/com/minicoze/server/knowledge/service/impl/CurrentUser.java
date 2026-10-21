package com.minicoze.server.knowledge.service.impl;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 当前操作人。
 *
 * <p>JWT 的 subject 目前是用户名（骨架期未接入用户体系，见 JwtTokenProvider），
 * 但 created_by 是 BIGINT：subject 为纯数字时按其落库，否则兜底 0（系统/未知用户）。
 * 基础 A 落定「JWT 带 userId」后只需改本类一处。
 */
final class CurrentUser {

    private CurrentUser() {
    }

    static Long id() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return 0L;
        }
        try {
            long value = Long.parseLong(auth.getName());
            return value > 0 ? value : 0L;
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}