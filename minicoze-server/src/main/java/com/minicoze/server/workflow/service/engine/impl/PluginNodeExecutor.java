package com.minicoze.server.workflow.service.engine.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.service.engine.NodeExecutor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.Map;

@Component
public class PluginNodeExecutor implements NodeExecutor {

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    public PluginNodeExecutor(ObjectMapper objectMapper) {
        this.restTemplate = new RestTemplate();
        this.objectMapper = objectMapper;
    }

    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId) {
        try {
            // 🌟 核心修复：配置从 node.getData() 读取
            String toolName = "";
            JsonNode argsNode = null;

            if (node.getData() != null) {
                if (node.getData().has("toolName")) {
                    toolName = node.getData().get("toolName").asText();
                }
                if (node.getData().has("inputs")) {
                    argsNode = node.getData().get("inputs");
                }
            }

            if (toolName == null || toolName.isEmpty()) {
                throw new BusinessException(40000, "插件节点缺失 toolName 配置");
            }

            // 组装发给 Java 正式执行工具的请求体
            String javaUrl = "http://localhost:8081/api/tools/" + toolName + "/invoke";

            Map<String, Object> requestBody = new HashMap<>();
            Map<String, Object> argsMap = new HashMap<>();

            // 解析 inputs 数组
            if (argsNode != null && argsNode.isArray()) {
                for (JsonNode item : argsNode) {
                    if (item.has("name") && item.has("value")) {
                        argsMap.put(item.get("name").asText(), item.get("value").asText());
                    }
                }
            }
            requestBody.put("args", argsMap);
            requestBody.put("toolCallId", "call_" + System.currentTimeMillis());
            requestBody.put("agentId", "1001");

            // 组装 Header
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-Trace-Id", traceId);
            headers.set("X-Service-Token", System.getenv("AGENT_INTERNAL_TOKEN"));

            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

            System.out.println("🔌 插件节点正在请求 Java 工具执行接口，ToolName: " + toolName + ", Args: " + argsMap);

            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.postForObject(javaUrl, entity, Map.class);

            // 封装结果返回给下一个节点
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