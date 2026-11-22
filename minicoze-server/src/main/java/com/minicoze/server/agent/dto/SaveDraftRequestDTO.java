package com.minicoze.server.agent.dto;
import java.math.BigDecimal;
import jakarta.validation.constraints.*;
public record SaveDraftRequestDTO(
        @NotNull Long revision,
        @Size(max = 10000) String systemPrompt,
        @Size(max = 1000) String welcomeMessage,
        Long modelConfigId,
        Long visionConfigId,
        @DecimalMin("0.0") @DecimalMax("2.0") BigDecimal temperature,
        @DecimalMin(value = "0.0", inclusive = false) @DecimalMax("1.0") BigDecimal topP,
        @Min(1) Integer maxTokens,
        @Min(value = 0, message = "historyTurns 不能小于 0") Integer historyTurns,
        @Min(1) @Max(10) Integer toolCallLimit) {
    public SaveDraftRequestDTO(Long revision, String systemPrompt, String welcomeMessage,
            Long modelConfigId, BigDecimal temperature, BigDecimal topP, Integer maxTokens,
            Integer historyTurns, Integer toolCallLimit) {
        this(revision, systemPrompt, welcomeMessage, modelConfigId, null, temperature, topP,
                maxTokens, historyTurns, toolCallLimit);
    }
}
