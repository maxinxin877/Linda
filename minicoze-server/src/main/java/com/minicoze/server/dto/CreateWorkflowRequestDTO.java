package com.minicoze.server.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 创建工作流请求体。
 */
@Schema(description = "创建工作流请求体")
public class CreateWorkflowRequestDTO {

    @Schema(description = "工作流名称", example = "文本摘要工作流", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "name 不能为空")
    @Size(max = 50, message = "name 长度不能超过 50")
    private String name;

    @Schema(description = "工作流编码，全局唯一", example = "summary_flow", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "code 不能为空")
    @Size(max = 64, message = "code 长度不能超过 64")
    private String code;

    @Schema(description = "工作流描述", example = "输入长文本，自动生成摘要")
    @Size(max = 500, message = "description 长度不能超过 500")
    private String description;

    @Schema(description = "画布 JSON（nodes + edges）", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "definition 不能为空")
    private JsonNode definition;

    // ===== getter / setter =====
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public JsonNode getDefinition() { return definition; }
    public void setDefinition(JsonNode definition) { this.definition = definition; }
}