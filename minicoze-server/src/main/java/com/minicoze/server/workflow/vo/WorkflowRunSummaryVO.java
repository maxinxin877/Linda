package com.minicoze.server.workflow.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 运行记录列表行。
 *
 * 与 {@link WorkflowRunVO} 分开的理由：列表一次可能返回 20 行，每行再带
 * input/output/节点明细会让响应膨胀到几百 KB，而这些字段列表页一个字都不显示。
 * 详情页仍然走 {@code GET /workflow-runs/{runId}} 拿全量。
 *
 * durationMs 与 WorkflowRunVO 同口径：由起止时间现算，未结束时为 null，
 * 前端据此显示"进行中"而不是 0ms。
 */
@Schema(description = "工作流运行记录列表行")
public record WorkflowRunSummaryVO(

        @Schema(description = "运行记录 id") Long runId,

        @Schema(description = "工作流 id") Long workflowId,

        @Schema(description = "工作流名；工作流已删除时为 null") String workflowName,

        @Schema(description = "运行状态：running / success / failed", example = "success") String status,

        @Schema(description = "总耗时（整数毫秒）；未结束时为 null") Integer durationMs,

        @Schema(description = "本次运行消耗的总 token；未调模型时为 0 或 null") Integer totalTokens,

        @Schema(description = "失败原因，仅 failed 时有值") String errorMessage,

        @Schema(description = "链路 id，用于跳到对话链路详情") String traceId,

        @Schema(description = "开始时间，ISO-8601 带 +08:00") String startedAt,

        @Schema(description = "结束时间，同上；未结束时为 null") String endedAt) {
}
