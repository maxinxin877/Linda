package com.minicoze.server.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/**
 * 更新工作流请求体。
 * <p>所有字段可选，只更新传入的字段。
 */
@Schema(description = "更新工作流请求体")
public class UpdateWorkflowRequestDTO {

    @Schema(description = "工作流名称", example = "文本摘要工作流")
    @Size(max = 50, message = "name 长度不能超过 50")
    private String name;

    @Schema(description = "工作流描述", example = "输入长文本，自动生成摘要")
    @Size(max = 500, message = "description 长度不能超过 500")
    private String description;

    @Schema(description = "画布 JSON（nodes + edges）")
    private JsonNode definition;

    // ===== getter / setter =====
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public JsonNode getDefinition() { return definition; }
    public void setDefinition(JsonNode definition) { this.definition = definition; }
}