package com.minicoze.server.workflow.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 新建一条评测用例。
 *
 * expect 是一个「断言集合」而不是单一期望值：同一条用例往往要同时约束
 * 「状态成功 + 输出含关键词 + 耗时不超过 5s + token 不超过 2000」，
 * 拆成四个字段会让 DTO 越加越长，用一个 JSON 对象更稳定。
 */
public record CreateEvalCaseRequestDTO(
        @Schema(description = "用例名，例如「问退款应命中退款分支」") String name,
        @Schema(description = "工作流入参对象，键名要和 start 节点入参一致") JsonNode input,
        @Schema(description = "断言集合，可用键：statusEquals/contains/notContains/regex/jsonSchema/maxDurationMs/maxTokens")
        JsonNode expect,
        @Schema(description = "标签，逗号分隔，便于筛选") String tags
) {}
