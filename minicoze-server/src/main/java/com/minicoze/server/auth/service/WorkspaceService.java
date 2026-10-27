package com.minicoze.server.auth.service;

import com.minicoze.server.auth.entity.User;
import com.minicoze.server.auth.entity.Workspace;

/**
 * 个人空间服务。
 */
public interface WorkspaceService {

    /**
     * 取用户的个人空间，不存在则创建。
     * <p>注册与 OAuth 首次登录两条建号路径都走这里；对存量无空间用户是幂等补齐。
     */
    Workspace ensurePersonalWorkspace(User user);

    /** 按用户 ID 查个人空间，没有返回 null */
    Workspace findByUserId(Long userId);
}
