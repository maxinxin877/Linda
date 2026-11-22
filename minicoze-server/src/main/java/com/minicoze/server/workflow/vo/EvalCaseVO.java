package com.minicoze.server.workflow.vo;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDateTime;

/**
 * 评测用例视图。
 *
 * input / expect 原样回 JSON：用例是给前端编辑的，任何「翻译成扁平字段」的尝试
 * 都会在支持新断言时变成破坏性改动。
 */
public record EvalCaseVO(
        String caseId,
        String name,
        JsonNode input,
        JsonNode expect,
        String tags,
        boolean enabled,
        LocalDateTime createdAt
) {
}
