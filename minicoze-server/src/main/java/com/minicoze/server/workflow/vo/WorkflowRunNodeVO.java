package com.minicoze.server.workflow.vo;

import com.fasterxml.jackson.databind.JsonNode;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 链路钻取用：工作流单个节点的执行明细。
 *
 * 节点耗时由执行侧写入，历史数据里 start / end 这类空节点耗时是 0，前端按 0 展示即可，
 * 不要用「耗时 0 就是异常」来判定。
 */
@Schema(description = "工作流节点执行明细")
public record WorkflowRunNodeVO(

        @Schema(description = "节点记录 id") Long id,

        @Schema(description = "节点 id，对应工作流定义里的节点标识", example = "n1") String nodeId,

        @Schema(description = "节点类型，如 start / end / llm / knowledge / code", example = "start") String nodeType,

        @Schema(description = "节点状态，取值由执行侧写入", example = "success") String status,

        @Schema(description = "节点耗时（整数毫秒）") Integer durationMs,

        @Schema(description = "节点入参快照（jsonb 原样）") JsonNode input,

        @Schema(description = "节点出参快照（jsonb 原样）") JsonNode output,

        @Schema(description = "失败原因，仅失败时有值") String errorMessage,

        @Schema(description = "开始时间，ISO-8601 带 +08:00") String startedAt,

        @Schema(description = "结束时间，同上；未结束时为 null") String endedAt) {
}