package com.minicoze.server.agent.vo;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonFormat;

/**
 * 资源（知识库 / 插件 / 工作流）绑定行出参。
 *
 * <p>🔴 时间字段统一用 {@link OffsetDateTime} + 显式 +08:00（东八区）：
 * DB 是无时区 TIMESTAMP，出参若用 {@code LocalDateTime} 会丢时区语义。
 */
public record ResourceBindingVO(
        String bindId,
        String agentId,
        String resourceId,
        Boolean enabled,
        Integer topK,
        BigDecimal scoreThreshold,
        Map<String, Object> configJson,
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX") OffsetDateTime createdAt) {}
