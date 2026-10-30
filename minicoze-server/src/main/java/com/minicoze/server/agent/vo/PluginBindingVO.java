package com.minicoze.server.agent.vo;
import java.time.LocalDateTime; import java.util.Map;
public record PluginBindingVO(
        String bindId,
        String agentId,
        String pluginId,
        Boolean enabled,
        Map<String, Object> configJson,
        Integer sortOrder,
        LocalDateTime createdAt) {}
