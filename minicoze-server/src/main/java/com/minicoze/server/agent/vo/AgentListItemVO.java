package com.minicoze.server.agent.vo;

import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonFormat;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Agent 列表项")
public record AgentListItemVO(
        @Schema(description = "Agent ID，字符串形式")
        String id,
        String name,
        String description,
        String avatarUrl,
        String status,
        String revision,
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX")
        OffsetDateTime createdAt,
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX")
        OffsetDateTime updatedAt) {
}
