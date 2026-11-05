package com.minicoze.server.workflow.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "创建工作流请求体")
public class CreateWorkflowRequestDTO {
    @Schema(description = "工作流名称", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "name 不能为空")
    @Size(max = 50)
    private String name;

    @Schema(description = "工作流编码", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "code 不能为空")
    @Size(max = 64)
    private String code;

    @Schema(description = "工作流描述")
    @Size(max = 500)
    private String description;

    @Schema(description = "画布 JSON", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "definition 不能为空")
    private JsonNode definition;

    @Schema(description = "入参 JSON Schema")
    private JsonNode inputSchema;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public JsonNode getDefinition() { return definition; }
    public void setDefinition(JsonNode definition) { this.definition = definition; }

    public JsonNode getInputSchema() { return inputSchema; }
    public void setInputSchema(JsonNode inputSchema) { this.inputSchema = inputSchema; }
}