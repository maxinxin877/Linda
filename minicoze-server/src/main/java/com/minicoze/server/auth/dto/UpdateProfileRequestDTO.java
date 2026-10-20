package com.minicoze.server.auth.dto;

import jakarta.validation.constraints.Size;

/**
 * 更新当前用户信息请求 DTO。
 */
public class UpdateProfileRequestDTO {

    /** 昵称 */
    @Size(max = 128, message = "昵称长度不能超过 128 字符")
    private String nickname;

    /** 头像 URL */
    @Size(max = 512, message = "头像 URL 长度不能超过 512 字符")
    private String avatar;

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
}
