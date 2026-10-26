package com.minicoze.server.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

/**
 * 登录入参DTO
 */
public record LoginRequestDTO(

        @Schema(description = "用户名，本地注册时与邮箱一致", example = "user@example.com")
        @NotBlank(message = "用户名不能为空")
        String username,

        @Schema(description = "口令（占位，本阶段不校验）", example = "123456")
        @NotBlank(message = "口令不能为空")
        String password) {
}
