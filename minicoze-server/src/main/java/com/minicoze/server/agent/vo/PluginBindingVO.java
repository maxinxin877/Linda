package com.minicoze.server.agent.vo;

import java.time.OffsetDateTime;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonFormat;

public record PluginBindingVO(String bindId, String agentId, String pluginId, Boolean enabled,
                              Map<String, Object> configJson, Integer sortOrder,
                              @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX") OffsetDateTime createdAt) {
}