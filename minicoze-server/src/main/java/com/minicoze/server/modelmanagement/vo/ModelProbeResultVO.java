package com.minicoze.server.modelmanagement.vo;

import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonFormat;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 模型连通性探活结果。
 *
 * <p>🔴 <b>探活失败不是接口失败</b>：调用失败时 {@code code} 仍为 0，
 * 结论放在 {@code ok} / {@code reason}。前端只读这两个字段，不要按 {@code code} 分支。
 *
 * <p>🔴 本 VO 不含 Key、密文、IV，也不含上游响应体（上游 401 的 body 可能回显 Key 片段）。
 */
public record ModelProbeResultVO(

        @Schema(description = "模型配置 ID（字符串）", example = "1900000000000002001")
        String modelConfigId,

        @Schema(description = "实际调用模型标识", example = "deepseek-chat")
        String modelName,

        @Schema(description = "模型类型：chat / embedding / vision / video", example = "chat")
        String modelType,

        @Schema(description = "探活结论：true 通 / false 不通", example = "false")
        boolean ok,

        @Schema(description = "机器可读原因，见 docs/16 §3.3；UNSUPPORTED = 该类型没有同步探活端点（video）",
                example = "UNAUTHORIZED")
        String reason,

        @Schema(description = "人话提示，可直接展示；不含 Key 片段",
                example = "API Key 无效或已过期（上游 HTTP 401）")
        String message,

        @Schema(description = "耗时（毫秒）", example = "412")
        long latencyMs,

        @Schema(description = "上游 HTTP 状态；超时 / 连不上时为 null", example = "401")
        Integer httpStatus,

        @Schema(description = "测试时间（+08:00）", example = "2026-10-24T14:30:00+08:00")
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX")
        OffsetDateTime testedAt) {
}
