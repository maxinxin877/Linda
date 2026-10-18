package com.minicoze.server.workflow.vo;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

@Schema(description = "工作流绑定记录")
public record BindingVO(
        @Schema(description = "绑定记录ID") String bindId,
        @Schema(description = "Agent ID") String agentId,
        @Schema(description = "工作流 ID") String workflowId,
        @Schema(description = "工作流名称") String workflowName,
        @Schema(description = "是否启用") Boolean enabled,
        @Schema(description = "绑定配置") JsonNode configJson,
        @Schema(description = "绑定时间") LocalDateTime createdAt
) {}