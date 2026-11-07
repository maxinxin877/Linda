package com.minicoze.server.auth.dto;

import jakarta.validation.constraints.Size;

/**
 * 更新当前用户信息请求 DTO。
 */
public class UpdateProfileRequestDTO {

    /** 昵称 */
    @Size(max = 128, message = "昵称长度不能超过 128 字符")
    private String nickname;

    /** 头像：https:// 外链，或前端压缩后的 image base64 data URL */
    @Size(max = 200000, message = "头像内容长度不能超过 200000 字符（外链或压缩后的 base64）")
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
