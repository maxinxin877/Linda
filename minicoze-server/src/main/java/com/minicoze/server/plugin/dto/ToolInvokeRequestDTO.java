package com.minicoze.server.plugin.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "正式执行工具请求体")
public class ToolInvokeRequestDTO {

    @Schema(description = "工具入参", example = "{\"city\": \"北京\"}")
    private JsonNode args;

    @Schema(description = "工具调用ID（如果不传，后端会自动生成）")
    private String toolCallId;

    // ===== getter / setter =====
    public JsonNode getArgs() { return args; }
    public void setArgs(JsonNode args) { this.args = args; }

    public String getToolCallId() { return toolCallId; }
    public void setToolCallId(String toolCallId) { this.toolCallId = toolCallId; }
}