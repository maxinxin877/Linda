package com.minicoze.server.modelmanagement.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 新增服务商入参（仅创建自定义服务商，is_builtin 恒为 false） */
public record ModelProviderCreateDTO(

        @Schema(description = "服务商编码，小写字母开头，仅 a-z 0-9 _ -", example = "minimax")
        @NotBlank(message = "服务商编码不能为空")
        @Pattern(regexp = "^[a-z][a-z0-9_-]{1,49}$",
                message = "服务商编码须以小写字母开头，长度 2~50，仅含小写字母、数字、下划线、连字符")
        String code,

        @Schema(description = "服务商名称", example = "MiniMax")
        @NotBlank(message = "服务商名称不能为空")
        @Size(max = 50, message = "服务商名称最长 50 字符")
        String name,

        @Schema(description = "接入协议，当前仅支持 openai；不传默认 openai", example = "openai")
        String protocol,

        @Schema(description = "默认 API Base URL，必须 https 且非内网地址",
                example = "https://api.minimaxi.com/v1")
        @NotBlank(message = "baseUrl 不能为空")
        @Size(max = 255, message = "baseUrl 最长 255 字符")
        String baseUrl,

        @Schema(description = "图标 URL")
        @Size(max = 255, message = "icon 最长 255 字符")
        String icon,

        @Schema(description = "服务商描述")
        @Size(max = 500, message = "description 最长 500 字符")
        String description) {
}
