package com.minicoze.server.workflow.vo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

@Schema(description = "工作流绑定记录")
public record BindingVO(
        @Schema(description = "绑定记录ID")
        @JsonSerialize(using = ToStringSerializer.class)
        Long bindId,

        @Schema(description = "Agent ID")
        @JsonSerialize(using = ToStringSerializer.class)
        Long agentId,

        @Schema(description = "工作流 ID")
        @JsonSerialize(using = ToStringSerializer.class)
        Long workflowId,

        @Schema(description = "工作流名称")
        String workflowName,

        @Schema(description = "是否启用")
        Boolean enabled,

        @Schema(description = "绑定配置")
        JsonNode configJson,

        @Schema(description = "绑定时间")
        LocalDateTime createdAt
) {}