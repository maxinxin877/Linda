package com.minicoze.server.workflow.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 新建评测数据集。
 *
 * workflowId 用字符串收：雪花 id 是 19 位，前端 Number 存不下（会丢精度），
 * 项目内所有对外 id 一律字符串，这里不破例。
 */
public record CreateEvalDatasetRequestDTO(
        @Schema(description = "所属工作流 id") String workflowId,
        @Schema(description = "数据集名，例如「退款分流回归集」") String name,
        @Schema(description = "说明") String description
) {}
