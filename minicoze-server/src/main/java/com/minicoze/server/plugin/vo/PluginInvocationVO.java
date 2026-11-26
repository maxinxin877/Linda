package com.minicoze.server.plugin.vo;

import com.fasterxml.jackson.databind.JsonNode;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 链路钻取用：一次插件工具调用的明细。
 *
 * 与 plugin_invocation 表一一对应。args / output 是写入时落下的 jsonb 快照，
 * 原样透给前端按工具入参 schema 渲染，服务端不做二次解析，避免展示层与执行层两套裁剪逻辑。
 *
 * id 类字段用 Long，出参由 JacksonConfig 统一转字符串（防 JS 精度丢失）；
 * 耗时是整数毫秒，不是字符串。
 */
@Schema(description = "链路中的一次插件工具调用")
public record PluginInvocationVO(

        @Schema(description = "调用记录 id") Long id,

        @Schema(description = "插件 id") Long pluginId,

        @Schema(description = "插件名；插件已被删除时为 null") String pluginName,

        @Schema(description = "工具编码，裸 tool.code，不含插件前缀", example = "echo_text") String toolCode,

        @Schema(description = "调用状态，取值来自执行侧写入（小写），如 success / failed",
                example = "success") String status,

        @Schema(description = "模型生成的工具调用 id，可与消息里的 tool_call 对应") String toolCallId,

        @Schema(description = "所属消息 id；外部 SDK 入口可能为 null") Long messageId,

        @Schema(description = "入参快照（jsonb 原样）") JsonNode args,

        @Schema(description = "出参快照（jsonb，写入时已按上限截断）") JsonNode output,

        @Schema(description = "失败原因，仅失败时有值") String error,

        @Schema(description = "本跳耗时（整数毫秒）", example = "74") Integer durationMs,

        @Schema(description = "开始时间，ISO-8601 带 +08:00", example = "2026-11-06T20:27:38+08:00") String startedAt,

        @Schema(description = "结束时间，同上；未结束时为 null") String finishedAt,

        @Schema(description = "调用来源：agent / workflow / eval / manual / api / unknown",
                example = "workflow") String callerSource,

        @Schema(description = "发起调用的登录用户；内部服务或调度线程为 null") Long callerUserId,

        @Schema(description = "传输层重试次数，0 表示第一次就成功", example = "0") Integer retryCount) {
}