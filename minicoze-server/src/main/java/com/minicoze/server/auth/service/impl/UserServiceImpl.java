package com.minicoze.server.auth.service.impl;

import java.time.LocalDateTime;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.auth.entity.User;
import com.minicoze.server.auth.entity.Workspace;
import com.minicoze.server.auth.mapper.UserMapper;
import com.minicoze.server.auth.service.UserService;
import com.minicoze.server.auth.service.WorkspaceService;
import com.minicoze.server.auth.vo.CurrentUserVO;
import com.minicoze.server.auth.vo.WorkspaceVO;

/**
 * 用户服务实现。
 */
@Service
public class UserServiceImpl implements UserService {

    private final UserMapper userMapper;
    private final WorkspaceService workspaceService;
    private final BCryptPasswordEncoder passwordEncoder;

    public UserServiceImpl(UserMapper userMapper, WorkspaceService workspaceService) {
        this.userMapper = userMapper;
        this.workspaceService = workspaceService;
        this.passwordEncoder = new BCryptPasswordEncoder();
    }

    @Override
    @Transactional
    public User register(String username, String email, String password, String nickname) {
        if (findByUsername(username) != null) {
            throw new BusinessException(ErrorCode.USERNAME_EXISTS);
        }
        User user = new User();
        user.setUsername(username);
        user.setEmail(email);
        user.setPassword(passwordEncoder.encode(password));
        String defaultNickname = email != null ? email.split("@")[0] : username;
        user.setNickname(nickname != null && !nickname.isBlank() ? nickname.trim() : defaultNickname);
        user.setProvider("local");
        user.setCreatedAt(LocalDateTime.now());
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.insert(user);
        workspaceService.ensurePersonalWorkspace(user);
        return user;
    }

    @Override
    public User login(String username, String password) {
        User user = findByUsername(username);
        if (user == null || !passwordEncoder.matches(password, user.getPassword())) {
            throw new BusinessException(ErrorCode.EMAIL_OR_PASSWORD_WRONG);
        }
        return user;
    }

    @Override
    public User findByUsername(String username) {
        return userMapper.selectByUsername(username);
    }

    @Override
    public User findById(Long id) {
        return userMapper.selectById(id);
    }

    @Override
    public User findByEmail(String email) {
        return userMapper.selectByEmail(email);
    }

    @Override
    @Transactional
    public User findOrCreateOAuthUser(String provider, String oauthId, String email, String nickname, String avatar) {
        User user = userMapper.selectByOAuth(provider, oauthId);
        if (user == null && email != null) {
            user = findByEmail(email);
            if (user != null) {
                user.setProvider(provider);
                user.setOauthId(oauthId);
                user.setUpdatedAt(LocalDateTime.now());
                userMapper.updateById(user);
            }
        }
        if (user == null) {
            user = new User();
            user.setUsername(email != null ? email : provider + "_" + oauthId);
            user.setEmail(email);
            user.setNickname(nickname != null ? nickname : user.getUsername());
            user.setAvatar(avatar);
            user.setProvider(provider);
            user.setOauthId(oauthId);
            user.setCreatedAt(LocalDateTime.now());
            user.setUpdatedAt(LocalDateTime.now());
            userMapper.insert(user);
        }
        // OAuth 首次登录等价于注册；存量账号缺空间时也在这里幂等补齐
        workspaceService.ensurePersonalWorkspace(user);
        return user;
    }

    @Override
    public User updateProfile(Long userId, String nickname, String avatar) {
        User user = findById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户不存在");
        }
        if (nickname != null) {
            user.setNickname(nickname.trim());
        }
        if (avatar != null) {
            user.setAvatar(avatar.trim().isEmpty() ? null : avatar.trim());
        }
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.updateById(user);
        return user;
    }

    @Override
    public void changePassword(Long userId, String oldPassword, String newPassword) {
        User user = findById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户不存在");
        }
        if (user.getPassword() == null || !passwordEncoder.matches(oldPassword, user.getPassword())) {
            throw new BusinessException(ErrorCode.EMAIL_OR_PASSWORD_WRONG, "旧密码不正确");
        }
        user.setPassword(passwordEncoder.encode(newPassword));
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.updateById(user);
    }

    @Override
    public CurrentUserVO toCurrentUserVO(User user) {
        if (user == null) {
            return null;
        }
        CurrentUserVO vo = new CurrentUserVO();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setEmail(user.getEmail());
        vo.setNickname(user.getNickname());
        vo.setAvatar(user.getAvatar());
        vo.setCreatedAt(user.getCreatedAt());
        vo.setWorkspace(toWorkspaceVO(workspaceService.findByUserId(user.getId())));
        return vo;
    }

    private WorkspaceVO toWorkspaceVO(Workspace workspace) {
        if (workspace == null) {
            return null;
        }
        WorkspaceVO vo = new WorkspaceVO();
        vo.setId(workspace.getId());
        vo.setName(workspace.getName());
        vo.setDescription(workspace.getDescription());
        vo.setType(workspace.getType());
        return vo;
    }
}
