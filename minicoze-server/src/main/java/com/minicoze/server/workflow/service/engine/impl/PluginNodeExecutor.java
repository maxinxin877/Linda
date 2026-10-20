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
            // 1. 从节点配置里获取要调用的插件工具名（这里假设前端画布把配置存在了 config 字段，如果没有，可以写死测试）
            // 在真实场景中，CanvasGraphDTO.Node 应该有个 data 字段存工具名。这里为了跑通，先假设工具名叫 get_current_time
            // 💡 你后续可以改成动态读取 node 里的配置
            String toolName = "get_current_time";

            // 2. 组装发给 Java 插件接口的请求体
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("args", objectMapper.readValue(inputData, Map.class)); // 把上游的数据作为参数

            // 🌟 生成唯一的 toolCallId
            String toolCallId = "call_from_workflow_" + System.currentTimeMillis();
            requestBody.put("toolCallId", toolCallId);

            // 🌟 核心修复：组装 Header，把 traceId 和 agentId 传进去，保证全链路不断
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-Trace-Id", traceId); // 把上游的 traceId 透传过去
            headers.set("X-Agent-Id", "1001");  // 暂时写死一个 agentId，真实场景应从上下文获取
            headers.set("X-Service-Token", System.getenv("AGENT_INTERNAL_TOKEN"));

            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);
            // 3. 调你自己 Java 端写的正式执行接口
            String javaToolUrl = "http://localhost:8081/api/tools/" + toolName + "/invoke";
            System.out.println("🔌 插件节点正在请求 Java 工具执行接口: " + javaToolUrl);

            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.postForObject(javaToolUrl, entity, Map.class);

            // 4. 提取结果
            if (response == null || !response.containsKey("data")) {
                throw new BizException(50000, "工具执行返回格式错误");
            }

            // 包装结果返回给下一个节点
            Map<String, String> output = new HashMap<>();
            output.put("plugin_result", objectMapper.writeValueAsString(response.get("data")));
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