package com.minicoze.server.modelmanagement.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 更新服务商入参：**全部可选，只更新传入字段**。
 *
 * <p>{@code code} / {@code protocol} 只为"检测非法修改"而接收：
 * 传了且与原值不同 → 一律 {@code 40000}（内置服务商在权限校验阶段就已 {@code 44008}，走不到这里）。
 */
public record ModelProviderUpdateDTO(

        @Schema(description = "服务商名称")
        @Size(max = 50, message = "服务商名称最长 50 字符")
        String name,

        @Schema(description = "默认 API Base URL，必须 https 且非内网地址")
        @Size(max = 255, message = "baseUrl 最长 255 字符")
        String baseUrl,

        @Schema(description = "图标 URL")
        @Size(max = 255, message = "icon 最长 255 字符")
        String icon,

        @Schema(description = "服务商描述")
        @Size(max = 500, message = "description 最长 500 字符")
        String description,

        @Schema(description = "状态：active / disabled")
        @Pattern(regexp = "^$|^(active|disabled)$", message = "status 只能是 active 或 disabled")
        String status,

        @Schema(description = "不可修改；传入不同值会被拒绝")
        String code,

        @Schema(description = "不可修改；传入不同值会被拒绝")
        String protocol) {
}
