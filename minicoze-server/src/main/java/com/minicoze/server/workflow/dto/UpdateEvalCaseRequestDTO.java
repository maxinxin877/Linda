package com.minicoze.server.workflow.dto;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 修改用例的请求体。
 *
 * 这里刻意不做「部分字段更新」：name/input/expect 三个字段整体替换。
 * 评测用例是「断言」而不是文档，允许只改一半会让人以为旧断言还在生效。
 * enabled 单独可选，因为启停是一条独立操作。
 *
 * @param name    用例名（必填）
 * @param input   入参（必须是 JSON 对象）
 * @param expect  断言（必须是 JSON 对象，至少一条规则）
 * @param tags    标签，可空
 * @param enabled 是否启用；null 表示保持原值
 */
public record UpdateEvalCaseRequestDTO(
        String name,
        JsonNode input,
        JsonNode expect,
        String tags,
        Boolean enabled) {
}
