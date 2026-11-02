package com.minicoze.server.auth.vo;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 当前登录用户出参 VO。
 */
@Schema(description = "当前登录用户信息")
public class CurrentUserVO {

    @Schema(description = "用户 ID（字符串形式，避免 JS number 精度丢失）", example = "1")
    private String id;

    @Schema(description = "用户名（通常为邮箱）", example = "user@example.com")
    private String username;

    @Schema(description = "邮箱", example = "user@example.com")
    private String email;

    @Schema(description = "昵称", example = "User")
    private String nickname;

    @Schema(description = "头像 URL", example = "https://example.com/avatar.png")
    private String avatar;

    @Schema(description = "创建时间", example = "2026-10-10T10:00:00")
    private LocalDateTime createdAt;

    @Schema(description = "权限列表", example = "[\"ROLE_USER\"]")
    private List<String> authorities;

    public CurrentUserVO() {
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getNickname() {
        return nickname;
    }

    public void setNickname(String nickname) {
        this.nickname = nickname;
    }

    public String getAvatar() {
        return avatar;
    }

    public void setAvatar(String avatar) {
        this.avatar = avatar;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public List<String> getAuthorities() {
        return authorities;
    }

    public void setAuthorities(List<String> authorities) {
        this.authorities = authorities;
    }
}
