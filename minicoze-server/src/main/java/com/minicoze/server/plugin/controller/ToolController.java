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
    @PostMapping("/{toolName}/invoke")
    public Result<ToolInvokeVO> invokeTool(
            @PathVariable String toolName,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @RequestHeader(value = "X-Agent-Id", defaultValue = "1001") String agentId,
            @Valid @RequestBody ToolInvokeRequestDTO requestBody) { // 🌟 换成 DTO 接收

        if (traceId == null || traceId.trim().isEmpty()) {
            traceId = java.util.UUID.randomUUID().toString().replace("-", "");
        }

        // 从 DTO 中获取参数
        String toolCallId = requestBody.getToolCallId();
        if (toolCallId == null || toolCallId.isEmpty()) {
            toolCallId = "call_" + System.currentTimeMillis();
        }

        // 传给 Service
        return Result.success(pluginService.invokeTool(
                toolName,
                requestBody.getArgs(),
                traceId,
                toolCallId,
                agentId
        ));
    }
}