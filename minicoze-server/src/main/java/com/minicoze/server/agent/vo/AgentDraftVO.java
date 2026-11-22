package com.minicoze.server.agent.vo;

import java.math.BigDecimal;

public record AgentDraftVO(
        String agentId,
        String draftVersionId,
        String revision,
        String systemPrompt,
        String welcomeMessage,
        String modelConfigId,
        String modelProvider,
        String modelName,
        BigDecimal temperature,
        BigDecimal topP,
        Integer maxTokens,
        Integer historyTurns,
        Integer toolCallLimit,
        String visionConfigId) {

    public AgentDraftVO(String agentId, String draftVersionId, String revision,
            String systemPrompt, String welcomeMessage, String modelConfigId, String modelProvider,
            String modelName, BigDecimal temperature, BigDecimal topP, Integer maxTokens,
            Integer historyTurns, Integer toolCallLimit) {
        this(agentId, draftVersionId, revision, systemPrompt, welcomeMessage, modelConfigId,
                modelProvider, modelName, temperature, topP, maxTokens, historyTurns,
                toolCallLimit, null);
    }
}
