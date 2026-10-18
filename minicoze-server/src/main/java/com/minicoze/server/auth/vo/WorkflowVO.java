package com.minicoze.server.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

@Schema(description = "工作流列表项")
public record WorkflowVO(
        @Schema(description = "工作流 ID（字符串）", example = "1900000000000000001")
        String workflowId,

        @Schema(description = "工作流名称", example = "文本摘要工作流")
        String name,

        @Schema(description = "工作流编码", example = "summary_flow")
        String code,

        @Schema(description = "工作流描述", example = "输入长文本，自动生成摘要")
        String description,

        @Schema(description = "状态：draft / active / disabled", example = "draft")
        String status,

        @Schema(description = "创建时间", example = "2026-10-15T10:00:00+08:00")
        LocalDateTime createdAt,

        @Schema(description = "更新时间", example = "2026-10-15T10:00:00+08:00")
        LocalDateTime updatedAt
) {
}