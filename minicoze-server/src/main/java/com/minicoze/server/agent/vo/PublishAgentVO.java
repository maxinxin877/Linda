package com.minicoze.server.agent.vo;

import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonFormat;

/**
 * Agent 发布出参。
 *
 * <p>🔴 时间字段统一用 {@link OffsetDateTime} + 显式 +08:00（东八区）：
 * DB 是无时区 TIMESTAMP，出参若用 {@code LocalDateTime} 会丢时区语义。
 */
public record PublishAgentVO(
        String agentId,
        String versionId,
        Integer versionNo,
        String status,
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX") OffsetDateTime publishedAt) {}
