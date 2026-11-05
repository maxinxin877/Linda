package com.minicoze.server.plugin.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

@Schema(description = "测试工具请求体")
public class TestToolRequestDTO {
    @Schema(description = "测试入参", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "args 不能为空")
    private JsonNode args;

    public JsonNode getArgs() { return args; }
    public void setArgs(JsonNode args) { this.args = args; }
}