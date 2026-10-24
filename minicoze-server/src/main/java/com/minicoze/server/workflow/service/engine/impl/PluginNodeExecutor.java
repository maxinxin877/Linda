package com.minicoze.server.workflow.service.engine.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.plugin.service.PluginService;
import com.minicoze.server.plugin.vo.ToolInvokeVO;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.service.engine.NodeExecutor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
public class PluginNodeExecutor implements NodeExecutor {

    private final ObjectMapper objectMapper;
    private final PluginService pluginService;

    public PluginNodeExecutor(ObjectMapper objectMapper, PluginService pluginService) {
        this.objectMapper = objectMapper;
        this.pluginService = pluginService;
    }

    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId) {
        try {
            String toolName = "";
            JsonNode argsNode = null;

            if (node.getData() != null) {
                if (node.getData().has("toolName")) toolName = node.getData().get("toolName").asText();
                if (node.getData().has("inputs")) argsNode = node.getData().get("inputs");
            }

            if (toolName == null || toolName.isEmpty()) {
                throw new BusinessException(40000, "插件节点缺失 toolName 配置");
            }

            Map<String, Object> argsMap = new HashMap<>();
            if (argsNode != null && argsNode.isArray()) {
                for (JsonNode item : argsNode) {
                    if (item.has("name") && item.has("value")) {
                        argsMap.put(item.get("name").asText(), item.get("value").asText());
                    }
                }
            }
            JsonNode argsJson = objectMapper.valueToTree(argsMap);
            String toolCallId = "call_" + System.currentTimeMillis();
            String agentId = "1001";

            Long realPluginId = pluginService.getPluginIdByToolCode(toolName);

            System.out.println("🔌 插件节点正在通过进程内调用执行工具，ToolName: " + toolName + ", Args: " + argsMap);

            ToolInvokeVO response = pluginService.invokeTool(
                    String.valueOf(realPluginId),
                    toolName,
                    argsJson,
                    traceId,
                    toolCallId,
                    agentId
            );

            Map<String, String> output = new HashMap<>();
            output.put("output", objectMapper.writeValueAsString(response));
            return objectMapper.writeValueAsString(output);

        } catch (Exception e) {
            throw new BusinessException(50000, "插件节点执行失败: " + e.getMessage());
        }
    }

    @Override
    public String getType() {
        return "plugin";
    }
}