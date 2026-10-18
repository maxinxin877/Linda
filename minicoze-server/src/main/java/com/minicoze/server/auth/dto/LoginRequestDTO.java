package com.minicoze.server.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

/**
 * 登录入参占位 DTO：命名遵循后端分层规范（dto 包下类名以 DTO 结尾）。
 * <p>口令在本阶段不做任何校验，接入真实用户体系后由 Service 层校验。
 */
public record LoginRequestDTO(

        @Schema(description = "用户名（占位，任意非空值）", example = "demo")
        @NotBlank(message = "用户名不能为空")
        String username,

        @Schema(description = "口令（占位，本阶段不校验）", example = "123456")
        @NotBlank(message = "口令不能为空")
        String password) {
}
