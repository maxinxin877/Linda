package com.minicoze.server.vo;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

@Schema(description = "工作流绑定记录")
public record BindingVO(
        @Schema(description = "绑定记录ID", example = "1900000000000000021")
        String bindId,

        @Schema(description = "Agent ID", example = "1900000000000000101")
        String agentId,

        @Schema(description = "工作流 ID", example = "1900000000000000001")
        String workflowId,

        @Schema(description = "工作流名称（连表查询补充）", example = "文本摘要工作流")
        String workflowName,

        @Schema(description = "是否启用", example = "true")
        Boolean enabled,

        @Schema(description = "绑定配置")
        JsonNode configJson,

        @Schema(description = "绑定时间", example = "2026-10-15T10:00:00+08:00")
        LocalDateTime createdAt
) {
}