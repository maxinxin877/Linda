package com.minicoze.server.workflow.vo;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 单条用例的执行结果。
 *
 * workflowRunId 让「这条为什么没过」可以一路点到节点流水，
 * 而不是只留一句「内容不匹配」。
 */
public record EvalCaseResultVO(
        String caseId,
        String caseName,
        String workflowRunId,
        String status,
        boolean passed,
        Integer durationMs,
        Long totalTokens,
        JsonNode scores,
        String errorMessage
) {
}
