package com.minicoze.server.workflow.vo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

@Schema(description = "工作流详情")
public record WorkflowDetailVO(
        @Schema(description = "工作流 ID")
        @JsonSerialize(using = ToStringSerializer.class)
        Long workflowId,

        @Schema(description = "工作流名称")
        String name,

        @Schema(description = "工作流编码")
        String code,

        @Schema(description = "工作流描述")
        String description,

        @Schema(description = "画布 JSON")
        JsonNode definition,

        @Schema(description = "入参 JSON Schema")
        JsonNode inputSchema,

        @Schema(description = "状态")
        String status,

        @Schema(description = "创建时间")
        LocalDateTime createdAt,

        @Schema(description = "更新时间")
        LocalDateTime updatedAt
) {}