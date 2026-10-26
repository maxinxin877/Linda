package com.minicoze.server.modelmanagement.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 批量可用性校验的单条结果。
 *
 * <p>不抛异常，让调用方（核心 A 发布前体检）能一次拿到全部不可用项，
 * 而不是撞到第一个就中断。
 */
public record ModelAvailabilityVO(

        @Schema(description = "模型配置 ID（字符串）", example = "1900000000000002001")
        String id,

        @Schema(description = "是否可用", example = "false")
        boolean available,

        @Schema(description = "不可用原因；可用时为 null", example = "所属服务商已停用")
        String reason,

        @Schema(description = "实际调用模型标识", example = "deepseek-chat")
        String modelName,

        @Schema(description = "服务商名称", example = "DeepSeek（深度求索）")
        String providerName) {
}
