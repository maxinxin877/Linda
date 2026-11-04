package com.minicoze.server.plugin.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

@Schema(description = "正式执行工具请求体")
public class ToolInvokeRequestDTO {

    @Schema(description = "Agent ID", requiredMode = Schema.RequiredMode.REQUIRED, example = "1001")
    @NotBlank(message = "agentId 不能为空")
    private String agentId;

    @Schema(description = "工具调用ID（如果不传，后端会自动生成）", example = "call_001")
    private String toolCallId;

    @Schema(description = "工具入参", example = "{\"city\": \"北京\"}")
    private JsonNode args;

    // ===== getter / setter =====
    public String getAgentId() { return agentId; }
    public void setAgentId(String agentId) { this.agentId = agentId; }

    public String getToolCallId() { return toolCallId; }
    public void setToolCallId(String toolCallId) { this.toolCallId = toolCallId; }

    public JsonNode getArgs() { return args; }
    public void setArgs(JsonNode args) { this.args = args; }
}