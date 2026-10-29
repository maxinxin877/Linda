package com.minicoze.server.agent.vo;
import java.math.BigDecimal; import java.time.LocalDateTime; import java.util.Map;
public record ResourceBindingVO(
        String bindId,
        String agentId,
        String resourceId,
        Boolean enabled,
        Integer topK,
        BigDecimal scoreThreshold,
        Map<String, Object> configJson,
        LocalDateTime createdAt) {}
