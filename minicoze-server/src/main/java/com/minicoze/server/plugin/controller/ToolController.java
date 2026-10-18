package com.minicoze.server.plugin.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.Result;
import com.minicoze.server.plugin.service.PluginService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Tag(name = "工具执行", description = "核心 E/C 调用的正式工具执行接口")
@RestController
@RequestMapping("/tools")
public class ToolController {

    private final PluginService pluginService;
    private final ObjectMapper objectMapper;

    public ToolController(PluginService pluginService, ObjectMapper objectMapper) {
        this.pluginService = pluginService;
        this.objectMapper = objectMapper;
    }

    @Operation(summary = "正式执行工具（供核心E/C调用）")
    @PostMapping("/{toolName}/invoke")
    public Result<Map<String, Object>> invokeTool(
            @PathVariable String toolName,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @RequestHeader(value = "X-Agent-Id", defaultValue = "1001") String agentId,
            @RequestBody Map<String, Object> requestBody) {

        if (traceId == null || traceId.trim().isEmpty()) {
            traceId = java.util.UUID.randomUUID().toString().replace("-", "");
        }

        JsonNode args = null;
        if (requestBody.containsKey("args")) {
            args = objectMapper.valueToTree(requestBody.get("args"));
        }
        String toolCallId = (String) requestBody.getOrDefault("toolCallId", "call_" + System.currentTimeMillis());

        return Result.success(pluginService.invokeTool(toolName, args, traceId, toolCallId, agentId));
    }
}