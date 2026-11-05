package com.minicoze.server.openapi.vo;

import java.util.List;

/**
 * /run 的响应 data，见接口文档 §2.1。
 *
 * <p>字段来源全部是 SSE 帧聚合：content ← 所有 token.delta 拼接、
 * references ← 全部 reference 帧、toolCalls ← tool_call 与同 toolCallId 的 tool_result 合并、
 * usage ← done 帧。
 *
 * <p>⚠️ 不返回 agentVersion（v1.2 已定）。
 */
public record RunResponseVO(
        String messageId,
        String agentId,
        String content,
        List<ReferenceVO> references,
        List<ToolCallVO> toolCalls,
        UsageVO usage,
        String requestId
) {

    /**
     * 知识库引用片段。score 是原始相似度，核心 B 无 Rerank
     */
    public record ReferenceVO(Integer index,
                              String docName,
                              String chunkId,
                              Double score,
                              String snippet) {
    }

    /**
     * 工具调用。⚠️ 只有 resultPreview，没有完整 input / output —— 核心 E 不落库完整入参出参。
     * toolName 为「域__工具名」双下划线格式，原样透传不解析。
     */
    public record ToolCallVO(String toolCallId,
                             String toolName,
                             String status,
                             String resultPreview,
                             Integer durationMs) {
    }

    public record UsageVO(Integer promptTokens,
                          Integer completionTokens,
                          Integer totalTokens,
                          Integer ttftMs,
                          Integer durationMs) {
    }
}