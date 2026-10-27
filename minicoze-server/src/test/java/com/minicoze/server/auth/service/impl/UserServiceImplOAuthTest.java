package com.minicoze.server.auth.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.minicoze.server.auth.entity.User;
import com.minicoze.server.auth.mapper.UserMapper;
import com.minicoze.server.auth.service.WorkspaceService;

/**
 * {@link UserServiceImpl#findOrCreateOAuthUser} 的分支测试：首次登录新建、按邮箱绑定存量账号、
 * 已绑定账号再次登录、第三方未返回邮箱。
 */
class UserServiceImplOAuthTest {

    private static final String OAUTH_ID = "331543425";
    private static final String EMAIL = "15605749009@163.com";

    private UserMapper userMapper;
    private WorkspaceService workspaceService;
    private UserServiceImpl service;

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        workspaceService = mock(WorkspaceService.class);
        service = new UserServiceImpl(userMapper, workspaceService);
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
    @DisplayName("首次第三方登录：新建用户写入第三方昵称并补齐个人空间")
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
        verify(workspaceService).ensurePersonalWorkspace(created);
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
        verify(workspaceService).ensurePersonalWorkspace(bound);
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
        verify(workspaceService).ensurePersonalWorkspace(bound);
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
}
