package com.minicoze.server.workflow.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "更新工作流请求体")
public class UpdateWorkflowRequestDTO {
    @Schema(description = "工作流名称")
    @Size(max = 50)
    private String name;

    @Schema(description = "工作流描述")
    @Size(max = 500)
    private String description;

    @Schema(description = "画布 JSON")
    private JsonNode definition;

    @Schema(description = "状态：draft/active/disabled")
    @Pattern(regexp = "draft|active|disabled", message = "status 只能是 draft/active/disabled")
    private String status;

    @Schema(description = "入参 JSON Schema")
    private JsonNode inputSchema;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public JsonNode getDefinition() { return definition; }
    public void setDefinition(JsonNode definition) { this.definition = definition; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public JsonNode getInputSchema() { return inputSchema; }
    public void setInputSchema(JsonNode inputSchema) { this.inputSchema = inputSchema; }
}