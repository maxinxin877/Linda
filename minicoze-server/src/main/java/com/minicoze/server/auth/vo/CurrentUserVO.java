package com.minicoze.server.auth.vo;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 当前登录用户出参 VO（占位：仅用户名与权限标识，不含用户资料）。
 */
public record CurrentUserVO(

        @Schema(description = "用户名（来自 JWT subject）", example = "demo")
        String username,

        @Schema(description = "权限标识列表（来自 JWT roles 声明）", example = "[\"ROLE_USER\"]")
        List<String> authorities) {
}
