package com.minicoze.server.auth.service.impl;

import java.time.LocalDateTime;

import org.springframework.stereotype.Service;

import com.minicoze.server.auth.entity.User;
import com.minicoze.server.auth.entity.Workspace;
import com.minicoze.server.auth.mapper.WorkspaceMapper;
import com.minicoze.server.auth.service.WorkspaceService;

/**
 * 个人空间服务实现。
 */
@Service
public class WorkspaceServiceImpl implements WorkspaceService {

    private static final String TYPE_PERSONAL = "personal";

    private final WorkspaceMapper workspaceMapper;

    public WorkspaceServiceImpl(WorkspaceMapper workspaceMapper) {
        this.workspaceMapper = workspaceMapper;
    }

    @Override
    public Workspace ensurePersonalWorkspace(User user) {
        Workspace existing = workspaceMapper.selectByUserId(user.getId());
        if (existing != null) {
            return existing;
        }
        Workspace workspace = new Workspace();
        workspace.setUserId(user.getId());
        workspace.setName(buildName(user));
        workspace.setType(TYPE_PERSONAL);
        workspace.setCreatedAt(LocalDateTime.now());
        workspace.setUpdatedAt(LocalDateTime.now());
        workspaceMapper.insert(workspace);
        return workspace;
    }

    @Override
    public Workspace findByUserId(Long userId) {
        return workspaceMapper.selectByUserId(userId);
    }

    private String buildName(User user) {
        String owner = user.getNickname() != null && !user.getNickname().isBlank()
                ? user.getNickname().trim()
                : user.getUsername();
        return owner + " 的空间";
    }
}
