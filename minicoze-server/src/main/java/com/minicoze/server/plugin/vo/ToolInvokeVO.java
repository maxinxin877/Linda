package com.minicoze.server.plugin.vo;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "工具执行返回结果")
public record ToolInvokeVO(
        @Schema(description = "工具调用 ID") String toolCallId,  //模型给的字符串
        @Schema(description = "是否成功") Boolean success,
        @Schema(description = "执行结果数据") Object data,
        @Schema(description = "错误信息") String error,
        @Schema(description = "耗时(ms)") Integer durationMs
) {}