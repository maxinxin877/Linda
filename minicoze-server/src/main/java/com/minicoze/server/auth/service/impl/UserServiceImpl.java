package com.minicoze.server.auth.service.impl;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.auth.entity.User;
import com.minicoze.server.auth.mapper.UserMapper;
import com.minicoze.server.auth.service.UserService;
import com.minicoze.server.auth.vo.CurrentUserVO;

/**
 * 用户服务实现。
 */
@Service
public class UserServiceImpl implements UserService {

    /**
     * 头像允许的 data URL 形态：只收图片 MIME + 标准 base64 字符集。
     * 刻意写死白名单，别让 data:text/html 或 data:application/javascript 蹭进同一分支。
     */
    private static final Pattern DATA_IMAGE_AVATAR = Pattern.compile(
            "^data:image/(?:png|jpe?g|webp|gif);base64,[A-Za-z0-9+/=]+$");

    private final UserMapper userMapper;
    private final BCryptPasswordEncoder passwordEncoder;

    public UserServiceImpl(UserMapper userMapper) {
        this.userMapper = userMapper;
        this.passwordEncoder = new BCryptPasswordEncoder();
    }

    @Override
    @Transactional
    public User register(String username, String email, String password, String nickname) {
        String normalizedUsername = normalizeAccount(username);
        String normalizedEmail = normalizeAccount(email);
        if (findByUsername(normalizedUsername) != null) {
            throw new BusinessException(ErrorCode.USERNAME_EXISTS);
        }
        User user = new User();
        user.setUsername(normalizedUsername);
        user.setEmail(normalizedEmail);
        user.setPassword(passwordEncoder.encode(password));
        String defaultNickname = normalizedEmail != null
                ? normalizedEmail.split("@")[0]
                : normalizedUsername;
        user.setNickname(nickname != null && !nickname.isBlank() ? nickname.trim() : defaultNickname);
        user.setProvider("local");
        user.setTokenVersion(0L);
        user.setCreatedAt(LocalDateTime.now());
        user.setUpdatedAt(LocalDateTime.now());
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException ex) {
            // check-then-insert 不是原子的：并发下两条请求都能过查重，
            // 后插的那条撞 23505，必须转成语义化错误而不是兜底 500
            throw new BusinessException(ErrorCode.USERNAME_EXISTS);
        }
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
        return userMapper.selectByUsername(normalizeAccount(username));
    }

    @Override
    public User findById(Long id) {
        return userMapper.selectById(id);
    }

    @Override
    public User findByEmail(String email) {
        return userMapper.selectByEmail(normalizeAccount(email));
    }

    /**
     * 账号标识归一化（username 与 email 共用）：本项目 username 即邮箱，PG 的 {@code =} 大小写敏感，
     * 不归一会出现 {@code User@Example.com} 与 {@code user@example.com} 两个账号。
     * 空白串按缺失处理返回 null。
     */
    private static String normalizeAccount(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }

    @Override
    public User findOrCreateOAuthUser(String provider, String oauthId, String email,
                                      String nickname, String avatar) {
        // 注意：本方法刻意不再标 @Transactional。
        //
        // 原因：并发首次登录时，两个请求可能同时走到 insert，其中一个会撞
        // uk_user_oauth_identity 唯一约束。放在事务里的话，撞约束会让整个事务进入
        // aborted 状态，后续在同一个事务里再查库会继续报错，没机会优雅降级。
        // 去掉事务后，insert 失败即回滚这一条语句，可以干净地重新查询并返回已存在的用户。
        //
        // 「查 → 没有则插」这一步的原子性由数据库唯一约束保证（V1.6.8），不靠应用层判断。
        try {
            return doFindOrCreateOAuthUser(provider, oauthId, email, nickname, avatar);
        } catch (DuplicateKeyException e) {
            // 并发下另一个请求刚插入了同一身份：重查一次直接复用，
            // 用户看到的是正常登录，而不是一个 500。
            User existing = userMapper.selectByOAuth(provider, oauthId);
            if (existing != null) {
                return existing;
            }
            throw e;
        }
    }

    private User doFindOrCreateOAuthUser(String provider, String oauthId, String email,
                                         String nickname, String avatar) {
        String normalizedEmail = normalizeAccount(email);
        User user = userMapper.selectByOAuth(provider, oauthId);
        if (user == null && normalizedEmail != null) {
            user = findByEmail(normalizedEmail);
            if (user != null) {
                user.setProvider(provider);
                user.setOauthId(oauthId);
                user.setUpdatedAt(LocalDateTime.now());
                userMapper.updateById(user);
            }
        }
        if (user == null) {
            user = new User();
            user.setUsername(normalizedEmail != null ? normalizedEmail : provider + "_" + oauthId);
            user.setEmail(normalizedEmail);
            user.setNickname(nickname != null ? nickname : user.getUsername());
            user.setAvatar(avatar);
            user.setProvider(provider);
            user.setOauthId(oauthId);
            user.setTokenVersion(0L);
            user.setCreatedAt(LocalDateTime.now());
            user.setUpdatedAt(LocalDateTime.now());
            userMapper.insert(user);
        }
        return user;
    }

    @Override
    public User updateProfile(Long userId, String nickname, String avatar) {
        User user = findById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户不存在");
        }
        if (nickname != null) {
            String trimmedNickname = nickname.trim();
            if (trimmedNickname.isEmpty()) {
                // 传了 null 才是「不改昵称」；传空白串是用户把昵称清空，
                // 直接存库会让前端悄悄回落到 username，必须明确拒绝（审查报告 P3 4.4）
                throw new BusinessException(ErrorCode.PARAM_INVALID, "昵称不能为空");
            }
            user.setNickname(trimmedNickname);
        }
        if (avatar != null) {
            String trimmedAvatar = avatar.trim();
            if (trimmedAvatar.isEmpty()) {
                user.setAvatar(null);
            } else if (!isAllowedAvatar(trimmedAvatar)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "头像必须是 https:// 外链，或 image 类型的 base64 data URL");
            } else {
                user.setAvatar(trimmedAvatar);
            }
        }
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.updateById(user);
        return user;
    }

    /** 头像只认两种形态：https 外链、或图片类型的 base64 data URL */
    private boolean isAllowedAvatar(String avatar) {
        return avatar.startsWith("https://") || DATA_IMAGE_AVATAR.matcher(avatar).matches();
    }

    @Override
    @Transactional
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
        // 改密必须同事务吊销旧令牌：JWT 无过期机制，不吊销的话攻击者手上那张
        // 还能用满 2 小时，被窃的刷新令牌更能在 48 小时内不断换新（审查报告 P2 3.3 / 3.7）
        revokeAllTokens(userId);
    }

    @Override
    public Long tokenVersionOf(Long userId) {
        if (userId == null) {
            return null;
        }
        return userMapper.selectTokenVersionById(userId);
    }

    @Override
    public void saveRefreshJti(Long userId, String jti) {
        userMapper.updateRefreshJti(userId, jti);
    }

    @Override
    @Transactional
    public void revokeAllTokens(Long userId) {
        userMapper.revokeTokens(userId);
    }

    @Override
    public CurrentUserVO toCurrentUserVO(User user) {
        if (user == null) {
            return null;
        }
        CurrentUserVO vo = new CurrentUserVO();
        vo.setId(user.getId() != null ? String.valueOf(user.getId()) : null);
        vo.setUsername(user.getUsername());
        vo.setEmail(user.getEmail());
        vo.setNickname(user.getNickname());
        vo.setAvatar(user.getAvatar());
        vo.setCreatedAt(user.getCreatedAt());
        return vo;
    }
}
