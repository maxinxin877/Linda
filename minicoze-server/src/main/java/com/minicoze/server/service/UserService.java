package com.minicoze.server.service;

import com.minicoze.server.entity.User;
import com.minicoze.server.entity.Workspace;
import com.minicoze.server.vo.CurrentUserVO;
import com.minicoze.server.vo.WorkspaceVO;

/**
 * 用户服务接口。
 */
public interface UserService {

    User register(String username, String email, String password, String nickname);

    User login(String username, String password);

    User findByUsername(String username);

    User findById(Long id);

    User findByEmail(String email);

    User findOrCreateOAuthUser(String provider, String oauthId, String email, String nickname, String avatar);

    /**
     * 更新当前用户的基本信息（昵称、头像等）。
     */
    User updateProfile(Long userId, String nickname, String avatar);

    /**
     * 修改当前用户密码。
     */
    void changePassword(Long userId, String oldPassword, String newPassword);

    CurrentUserVO toCurrentUserVO(User user);

    /**
     * 将工作空间转换为简要 VO。
     */
    WorkspaceVO toWorkspaceVO(Workspace workspace);
}
