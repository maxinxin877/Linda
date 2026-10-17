package com.minicoze.server.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "创建插件工具请求体")
public class CreatePluginToolRequestDTO {

    @Schema(description = "工具名称", example = "get_weather", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "name 不能为空")
    @Size(max = 50, message = "name 长度不能超过 50")
    private String name;

    @Schema(description = "工具编码", example = "weather__get_weather", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "code 不能为空")
    @Size(max = 64, message = "code 长度不能超过 64")
    private String code;

    @Schema(description = "工具描述，给模型看", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "description 不能为空")
    @Size(max = 1000, message = "description 长度不能超过 1000")
    private String description;

    @Schema(description = "输入参数 JSON Schema", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "parameters 不能为空")
    private JsonNode parameters;

    @Schema(description = "输出参数 JSON Schema")
    private JsonNode outputSchema;

    // ===== getter / setter =====
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public JsonNode getParameters() { return parameters; }
    public void setParameters(JsonNode parameters) { this.parameters = parameters; }
    public JsonNode getOutputSchema() { return outputSchema; }
    public void setOutputSchema(JsonNode outputSchema) { this.outputSchema = outputSchema; }
}