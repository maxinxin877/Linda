package com.minicoze.server.agent.vo;
import java.math.BigDecimal; import java.util.List;
public record AgentRuntimeConfigVO(
        String agentId,
        String createdBy,
        String versionId,
        String systemPrompt,
        String modelConfigId,
        String modelProvider,
        String modelName,
        BigDecimal temperature,
        BigDecimal topP,
        Integer maxTokens,
        Integer historyTurns,
        List<Long> workflows,
        List<Long> kbs,
        List<Long> plugins) {}
