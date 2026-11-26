package com.minicoze.server.plugin.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.plugin.dto.ToolInvokeRequestDTO;
import com.minicoze.server.plugin.service.PluginService;
import com.minicoze.server.plugin.vo.ToolInvokeVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@Tag(name = "工具执行", description = "核心 E/C 调用的正式工具执行接口")
@RestController
@RequestMapping("/tools")
public class ToolController {

    private final PluginService pluginService;

    public ToolController(PluginService pluginService) {
        this.pluginService = pluginService;
    }

    @Operation(summary = "正式执行工具（供核心E/C调用）")
    @PostMapping("/{pluginId}/{toolCode}/invoke")
    public Result<ToolInvokeVO> invokeTool(
            @PathVariable String pluginId,
            @PathVariable String toolCode,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @Valid @RequestBody ToolInvokeRequestDTO requestBody) {

        if (traceId == null || traceId.trim().isEmpty()) {
            traceId = java.util.UUID.randomUUID().toString().replace("-", "");
        }

        String toolCallId = requestBody.getToolCallId();
        if (toolCallId == null || toolCallId.isEmpty()) {
            toolCallId = "call_" + System.currentTimeMillis();
        }

        return Result.success(pluginService.invokeTool(
                pluginId,
                toolCode,
                requestBody.getArgs(),
                traceId,
                toolCallId,
                requestBody.getAgentId(),
                // HTTP 直调入口：调用方是别的服务或脚本，不是 Agent 运行时
                "api"
        ));
    }
}