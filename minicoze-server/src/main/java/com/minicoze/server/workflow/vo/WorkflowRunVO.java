package com.minicoze.server.workflow.vo;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 链路钻取用：一次工作流运行及其节点明细。
 *
 * durationMs 由 endedAt - startedAt 现算，不额外存列：
 * 库里只有起止时间，另存一个耗时字段迟早会和起止时间对不上。
 * 未结束（status 非终态）时为 null。
 */
@Schema(description = "链路中的一次工作流运行")
public record WorkflowRunVO(

        @Schema(description = "运行记录 id") Long id,

        @Schema(description = "工作流 id") Long workflowId,

        @Schema(description = "工作流名；工作流已删除时为 null") String workflowName,

        @Schema(description = "运行状态，取值由执行侧写入", example = "success") String status,

        @Schema(description = "触发该运行的工具调用 id") String toolCallId,

        @Schema(description = "所属消息 id；外部 SDK 入口可能为 null") Long messageId,

        @Schema(description = "运行入参快照（jsonb 原样）") JsonNode input,

        @Schema(description = "运行出参快照（jsonb 原样）") JsonNode output,

        @Schema(description = "失败原因，仅失败时有值") String errorMessage,

        @Schema(description = "运行总耗时（整数毫秒）；未结束时为 null") Integer durationMs,

        @Schema(description = "开始时间，ISO-8601 带 +08:00") String startedAt,

        @Schema(description = "结束时间，同上；未结束时为 null") String endedAt,

        @Schema(description = "节点执行明细，按记录顺序") List<WorkflowRunNodeVO> nodes) {
}