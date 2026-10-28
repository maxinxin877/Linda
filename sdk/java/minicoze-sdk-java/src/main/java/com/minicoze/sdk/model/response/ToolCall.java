package com.minicoze.sdk.model.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ToolCall(String toolCallId,
                       String toolName,
                       String status,
                       String resultPreview,
                       Integer durationMs) {
}
