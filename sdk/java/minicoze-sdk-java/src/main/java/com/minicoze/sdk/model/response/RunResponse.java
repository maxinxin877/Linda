package com.minicoze.sdk.model.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * /run 的聚合结果，字段与后端 RunResponseVO 一一对应。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RunResponse(String messageId,
                          String agentId,
                          String content,
                          List<Reference> references,
                          List<ToolCall> toolCalls,
                          Usage usage,
                          String requestId) {
}
