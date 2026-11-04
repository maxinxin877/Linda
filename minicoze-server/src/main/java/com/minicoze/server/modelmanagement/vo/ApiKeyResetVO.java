package com.minicoze.server.modelmanagement.vo;

import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonFormat;

import io.swagger.v3.oas.annotations.media.Schema;

/** 重置 Key 结果：只回脱敏前缀 + 时间，不回任何密文 */
public record ApiKeyResetVO(

        @Schema(description = "模型配置 ID", example = "1900000000000002001")
        String id,

        @Schema(description = "新的脱敏前缀", example = "sk-z****")
        String apiKeyPrefix,

        @Schema(description = "Key 更新时间（+08:00）", example = "2026-10-15T11:05:00+08:00")
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX")
        OffsetDateTime apiKeyUpdatedAt,

        @Schema(description = "记录更新时间（+08:00）", example = "2026-10-15T11:05:00+08:00")
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX")
        OffsetDateTime updatedAt) {
}
