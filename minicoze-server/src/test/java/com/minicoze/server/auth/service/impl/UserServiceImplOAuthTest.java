package com.minicoze.server.auth.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import com.minicoze.server.auth.entity.User;
import com.minicoze.server.auth.mapper.UserMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;

/**
 * {@link UserServiceImpl#findOrCreateOAuthUser} 的分支测试：首次登录新建、按邮箱绑定存量账号、
 * 已绑定账号再次登录、第三方未返回邮箱。
 */
class UserServiceImplOAuthTest {

    private static final String OAUTH_ID = "331543425";
    private static final String EMAIL = "15605749009@163.com";

    private UserMapper userMapper;
    private UserServiceImpl service;

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        service = new UserServiceImpl(userMapper);
    }

    private User storedUser(String nickname, String avatar) {
        User user = new User();
        user.setId(2L);
        user.setUsername(EMAIL);
        user.setEmail(EMAIL);
        user.setNickname(nickname);
        user.setAvatar(avatar);
        user.setProvider("github");
        user.setOauthId(OAUTH_ID);
        return user;
    }

    @Test
    @DisplayName("首次第三方登录：新建用户写入第三方昵称")
    void createsUserWithProviderNickname() {
        when(userMapper.selectByOAuth("github", OAUTH_ID)).thenReturn(null);
        when(userMapper.selectByEmail(EMAIL)).thenReturn(null);

        service.findOrCreateOAuthUser("github", OAUTH_ID, EMAIL, "ning16886", "https://github.com/a.png");

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        User created = captor.getValue();
        assertEquals("ning16886", created.getNickname());
        assertEquals(EMAIL, created.getUsername());
        assertEquals("github", created.getProvider());
        assertEquals(OAUTH_ID, created.getOauthId());
        assertEquals("https://github.com/a.png", created.getAvatar());
        verify(userMapper, never()).updateById(any(User.class));
    }

    @Test
    @DisplayName("第三方邮箱命中存量账号：补写 provider 与 oauthId")
    void bindsExistingUserByEmail() {
        User local = storedUser("凝", null);
        local.setProvider("local");
        local.setOauthId(null);
        when(userMapper.selectByOAuth("github", OAUTH_ID)).thenReturn(null);
        when(userMapper.selectByEmail(EMAIL)).thenReturn(local);

        service.findOrCreateOAuthUser("github", OAUTH_ID, EMAIL, "ning16886", null);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).updateById(captor.capture());
        User bound = captor.getValue();
        assertEquals("github", bound.getProvider());
        assertEquals(OAUTH_ID, bound.getOauthId());
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    @DisplayName("已绑定账号再次登录：不写库，昵称与头像保持本地值")
    void keepsStoredUserOnRepeatedLogin() {
        // 当前实现只在「按邮箱首次绑定」时 updateById，已绑定账号复用库里的昵称。
        // 如果以后改成每次登录都以第三方展示名为准刷新，这个用例会失败，届时一并更新。
        User bound = storedUser("凝", "https://mine/a.png");
        when(userMapper.selectByOAuth("github", OAUTH_ID)).thenReturn(bound);

        service.findOrCreateOAuthUser("github", OAUTH_ID, EMAIL, "ning16886", "https://github.com/a.png");

        assertEquals("凝", bound.getNickname());
        assertEquals("https://mine/a.png", bound.getAvatar());
        verify(userMapper, never()).insert(any(User.class));
        verify(userMapper, never()).updateById(any(User.class));
    }

    @Test
    @DisplayName("第三方未返回邮箱：用 provider + oauthId 兜底用户名与昵称")
    void createsUserWithoutEmail() {
        when(userMapper.selectByOAuth("github", OAUTH_ID)).thenReturn(null);

        service.findOrCreateOAuthUser("github", OAUTH_ID, null, null, null);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        User created = captor.getValue();
        assertNull(created.getEmail());
        assertEquals("github_331543425", created.getUsername());
        assertEquals("github_331543425", created.getNickname());
        verify(userMapper, never()).selectByEmail(any());
    }

    @Test
    @DisplayName("并发首次登录撞唯一约束：复用另一请求已建好的账号，不抛 500")
    void reusesUserCreatedByConcurrentRequest() {
        // 模拟并发：第一次查不到 → insert 撞 uk_user_oauth_identity →
        // 重查时能看到另一个请求刚插进去的那一行
        User concurrentlyCreated = storedUser("并发用户", null);
        when(userMapper.selectByOAuth("github", OAUTH_ID))
                .thenReturn(null)                      // 第一次：没查到
                .thenReturn(concurrentlyCreated);      // 撞约束后重查：拿到对方的
        when(userMapper.insert(any(User.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException(
                        "duplicate key value violates unique constraint \"uk_user_oauth_identity\""));

        User result = service.findOrCreateOAuthUser("github", OAUTH_ID, EMAIL, "新用户", null);

        // 关键：返回的是已存在的账号，而不是让用户看到 500
        assertEquals(concurrentlyCreated, result);
        assertEquals("并发用户", result.getNickname());
    }

    @Test
    @DisplayName("撞唯一约束但重查仍为空：原样抛出，不吞异常")
    void rethrowsWhenConflictUserStillMissing() {
        // 约束冲突却不代表这一对 (provider, oauthId) 存在（比如撞的是别的唯一索引，如 username），
        // 此时重查为空，必须把原异常抛出去，不能假装成功返回 null
        when(userMapper.selectByOAuth("github", OAUTH_ID)).thenReturn(null);
        when(userMapper.insert(any(User.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("duplicate key"));

        assertThrows(org.springframework.dao.DuplicateKeyException.class,
                () -> service.findOrCreateOAuthUser("github", OAUTH_ID, null, "新用户", null));
    }

    @Test
    @DisplayName("🔴 昵称传空白串 → 40000，绝不静默清空（报告 P3 4.4）")
    void rejectsBlankNickname() {
        when(userMapper.selectById(2L)).thenReturn(storedUser("凝", null));

        var ex = assertThrows(BusinessException.class,
                () -> service.updateProfile(2L, "   ", null));

        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode(),
                "空白昵称必须明确报错，存成空串会被前端悄悄回落到 username");
        verify(userMapper, never()).updateById(any(User.class));
    }

    @Test
    @DisplayName("🔴 改密成功后同事务吊销全部旧令牌（报告 P2 3.3）")
    void revokesAllTokensAfterPasswordChange() {
        User user = storedUser("凝", null);
        user.setPassword(new BCryptPasswordEncoder().encode("old-pass"));
        user.setRefreshJti("jti-current");
        when(userMapper.selectById(2L)).thenReturn(user);

        service.changePassword(2L, "old-pass", "new-pass");

        verify(userMapper).updateById(user);
        verify(userMapper).revokeTokens(2L);
    }
}
