package com.minicoze.server.auth.service;

import com.minicoze.server.auth.entity.User;
import com.minicoze.server.auth.vo.CurrentUserVO;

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
     * 取当前令牌版本号，供认证过滤器逐请求比对（审查报告 P2 3.3）。
     *
     * @return 用户不存在时返回 null，调用方据此判定令牌无效
     */
    Long tokenVersionOf(Long userId);

    /** 记录本次下发的刷新令牌 jti，使此前下发的刷新令牌失效（审查报告 P2 3.7） */
    void saveRefreshJti(Long userId, String jti);

    /**
     * 吊销该用户的全部令牌：{@code token_version + 1} 并清空 {@code refresh_jti}，
     * 使其手上所有 access / refresh 在下一次请求即失效。
     * <p>两个调用方：改密（审查报告 P2 3.3）、检测到刷新令牌重放时的止损处置。
     */
    void revokeAllTokens(Long userId);
}
