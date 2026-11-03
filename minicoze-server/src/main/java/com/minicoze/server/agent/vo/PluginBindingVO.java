package com.minicoze.server.agent.vo;

import java.time.OffsetDateTime;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonFormat;

/**
 * 插件绑定行出参。
 *
 * <p>🔴 时间字段统一用 {@link OffsetDateTime} + 显式 +08:00（东八区）：
 * DB 是无时区 TIMESTAMP，出参若用 {@code LocalDateTime} 会丢时区语义，
 * 前端/跨端解析出的时间不一致。统一由服务层的 {@code cn()} 做转换。
 */
public record PluginBindingVO(
        String bindId,
        String agentId,
        String pluginId,
        Boolean enabled,
        Map<String, Object> configJson,
        Integer sortOrder,
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX") OffsetDateTime createdAt) {}
