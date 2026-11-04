package com.minicoze.server.modelmanagement.vo;

import java.time.OffsetDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;

import io.swagger.v3.oas.annotations.media.Schema;

/** 服务商出参 */
public record ModelProviderVO(

        @Schema(description = "服务商 ID（字符串，防精度丢失）", example = "1900000000000001001")
        String id,

        @Schema(description = "服务商编码", example = "deepseek")
        String code,

        @Schema(description = "服务商名称", example = "DeepSeek（深度求索）")
        String name,

        @Schema(description = "接入协议", example = "openai")
        String protocol,

        @Schema(description = "默认 API Base URL", example = "https://api.deepseek.com/v1")
        String baseUrl,

        @Schema(description = "图标 URL")
        String icon,

        @Schema(description = "服务商描述")
        String description,

        @Schema(description = "是否系统内置", example = "true")
        boolean isBuiltin,

        @Schema(description = "状态", example = "active")
        String status,

        @Schema(description = "常用模型名建议（仅前端提示，不参与校验；自定义服务商为空）",
                example = "[\"deepseek-chat\"]")
        List<String> suggestedModels,

        @Schema(description = "创建时间（+08:00）", example = "2026-10-15T10:00:00+08:00")
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX")
        OffsetDateTime createdAt) {
}
