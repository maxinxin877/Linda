package com.minicoze.sdk.model.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Usage(Integer promptTokens,
                    Integer completionTokens,
                    Integer totalTokens,
                    Integer ttftMs,
                    Integer durationMs) {
}
