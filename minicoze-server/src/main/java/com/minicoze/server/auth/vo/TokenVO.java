package com.minicoze.server.auth.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 登录出参 VO：命名遵循后端分层规范（vo 包下类名以 VO 结尾）。
 */
public record TokenVO(

        @Schema(description = "访问令牌（JWT）")
        String accessToken,

        @Schema(description = "令牌类型，放在请求头时的前缀", example = "Bearer")
        String tokenType,

        @Schema(description = "有效期（秒）", example = "7200")
        long expiresIn) {
}
