package com.minicoze.server.workflow.service.engine.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.BizException;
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
            // 1. 🌟 解析前端传来的真实配置
            String toolName = "";
            JsonNode argsNode = null;

            try {
                JsonNode dataNode = objectMapper.readTree(inputData);

                // 获取工具名
                if (dataNode.has("toolName")) {
                    toolName = dataNode.get("toolName").asText();
                }

                // 获取工具参数（前端配的 inputs 会被变量引擎替换成真实值）
                if (dataNode.has("inputs")) {
                    argsNode = dataNode.get("inputs");
                }
            } catch (Exception e) {
                throw new BizException(40000, "插件节点配置解析失败，请检查 data 格式");
            }

            if (toolName == null || toolName.isEmpty()) {
                throw new BizException(40000, "插件节点缺失 toolName 配置");
            }

            // 2. 组装发给 Java 正式执行工具的请求体
            String javaUrl = "http://localhost:8081/api/tools/" + toolName + "/invoke";

            Map<String, Object> requestBody = new HashMap<>();

            // 把 inputs 数组转成 Map
            Map<String, Object> argsMap = new HashMap<>();
            if (argsNode != null && argsNode.isArray()) {
                for (JsonNode item : argsNode) {
                    if (item.has("name") && item.has("value")) {
                        argsMap.put(item.get("name").asText(), item.get("value").asText());
                    }
                }
            }
            requestBody.put("args", argsMap);
            requestBody.put("toolCallId", "call_" + System.currentTimeMillis());

            // 3. 组装 Header，透传 TraceId 和 安全令牌
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-Trace-Id", traceId);
            headers.set("X-Service-Token", System.getenv("AGENT_INTERNAL_TOKEN"));

            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

            System.out.println("🔌 插件节点正在请求 Java 工具执行接口，ToolName: " + toolName + ", Args: " + argsMap);

            // 4. 发送请求
            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.postForObject(javaUrl, entity, Map.class);

            // 5. 封装结果返回给下一个节点
            Map<String, String> output = new HashMap<>();
            // 直接把 Java 返回的 JSON 字符串化丢给下游
            output.put("output", objectMapper.writeValueAsString(response));

            return objectMapper.writeValueAsString(output);

        } catch (Exception e) {
            throw new BizException(50000, "插件节点执行失败: " + e.getMessage());
        }
    }

    @Override
    public String getType() {
        return "plugin";
    }
}