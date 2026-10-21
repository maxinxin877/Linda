package com.minicoze.server.agent.vo;

import java.time.LocalDateTime;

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
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {
}
