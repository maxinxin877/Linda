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
            // 1. 读画布字段
            JsonNode data = node.getData();
            if (data == null) {
                throw new BusinessException(40000, "插件节点缺失 data 配置");
            }

            String toolCode = "";
            if (data.has("toolName")) {
                toolCode = data.get("toolName").asText();
            } else if (data.has("toolCode")) {
                toolCode = data.get("toolCode").asText(); // 防御性兼容
            }

            if (toolCode == null || toolCode.isEmpty()) {
                throw new BusinessException(40000, "插件节点缺失 toolName 配置");
            }

            // 2. 组装 args
            JsonNode argsNode = data.get("inputs");
            Map<String, Object> argsMap = new HashMap<>();
            if (argsNode != null && argsNode.isArray()) {
                for (JsonNode item : argsNode) {
                    if (item.has("name") && item.has("value")) {
                        argsMap.put(
                                item.get("name").asText(),
                                objectMapper.convertValue(item.get("value"), Object.class)
                        );
                    }
                }
            }
            JsonNode argsJson = objectMapper.valueToTree(argsMap);

            // 3. agentId 兜底
            String agentId = "1001";
            try {
                JsonNode input = objectMapper.readTree(inputData);
                if (input != null && input.hasNonNull("agentId")) {
                    agentId = input.get("agentId").asText();
                }
            } catch (Exception ignored) {}

            String toolCallId = "call_" + System.currentTimeMillis();

            Long realPluginId = pluginService.getPluginIdByToolCode(toolCode);

            System.out.println("🔌 插件节点正在通过进程内调用执行工具，ToolName: " + toolCode + ", Args: " + argsMap);

            // 4. 进程内调用
            ToolInvokeVO response = pluginService.invokeTool(
                    String.valueOf(realPluginId),
                    toolCode,
                    argsJson,
                    traceId,
                    toolCallId,
                    agentId
            );

            Map<String, String> output = new HashMap<>();
            output.put("output", objectMapper.writeValueAsString(response));
            return objectMapper.writeValueAsString(output);

        } catch (BusinessException e) {
            // 关键：业务异常原样上抛，保留 40000/40400 语义
            throw e;
        } catch (Exception e) {
            throw new BusinessException(50000, "插件节点执行失败: " + e.getMessage());
        }
    }

    @Override
    public String getType() {
        return "plugin";
    }
}