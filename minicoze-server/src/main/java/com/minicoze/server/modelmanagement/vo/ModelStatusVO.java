package com.minicoze.server.modelmanagement.vo;

import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonFormat;

import io.swagger.v3.oas.annotations.media.Schema;

/** 启停结果 */
public record ModelStatusVO(

        @Schema(description = "模型配置 ID", example = "1900000000000002001")
        String id,

        @Schema(description = "当前状态", example = "disabled")
        String status,

        @Schema(description = "更新时间（+08:00）", example = "2026-10-15T11:00:00+08:00")
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX")
        OffsetDateTime updatedAt) {
}
