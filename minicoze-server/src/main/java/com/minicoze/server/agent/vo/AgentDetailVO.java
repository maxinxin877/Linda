package com.minicoze.server.agent.vo;

import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonFormat;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Agent 详情")
public record AgentDetailVO(
        @Schema(description = "Agent ID，字符串形式", example = "1900000000000000101")
        String id,
        String name,
        String description,
        String avatarUrl,
        String status,
        @Schema(description = "当前草稿版本 ID", example = "1900000000000000102")
        String currentDraftId,
        @Schema(description = "当前已发布版本 ID", example = "1900000000000000103")
        String publishedVersionId,
        String revision,
        boolean hasUnpublishedChanges,
        String createdBy,
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX")
        OffsetDateTime createdAt,
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX")
        OffsetDateTime updatedAt) {
}
