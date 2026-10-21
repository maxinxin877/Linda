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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

@Component
public class LlmNodeExecutor implements NodeExecutor {

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    public LlmNodeExecutor(ObjectMapper objectMapper) {
        this.restTemplate = new RestTemplate();
        this.objectMapper = objectMapper;
    }

    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId) {
        try {
            // 1. 解析前端配置的 prompt、systemPrompt 和 model
            String prompt = inputData;
            String systemPrompt = "";
            String modelName = "deepseek-v4-flash"; // 默认模型

            try {
                JsonNode dataNode = objectMapper.readTree(inputData);
                if (dataNode.has("userPrompt")) prompt = dataNode.get("userPrompt").asText();
                if (dataNode.has("systemPrompt")) systemPrompt = dataNode.get("systemPrompt").asText();
                if (dataNode.has("model")) modelName = dataNode.get("model").asText();
            } catch (Exception e) {
                // 如果解析失败，说明传进来的就是纯文本，直接当 prompt 用
            }

            // 2. 组装发给 Python 的请求体 (带上 system_prompt 和 model)
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("message", prompt);
            requestBody.put("history", new ArrayList<>());
            requestBody.put("system_prompt", systemPrompt);
            requestBody.put("model", modelName);

            // 3. 组装 Header 安全透传
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-Trace-Id", traceId);
            headers.set("X-Service-Token", System.getenv("AGENT_INTERNAL_TOKEN"));

            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

            // 4. 发送请求给 Python 的 /ai/chat
            String pythonUrl = "http://localhost:8000/ai/chat";
            System.out.println("🧠 LLM 节点正在请求 Python 大模型服务，Model: " + modelName + ", Prompt: " + prompt);

            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.postForObject(pythonUrl, entity, Map.class);

            if (response == null || !response.containsKey("reply")) {
                throw new BizException(50000, "Python 服务返回格式错误，缺少 reply 字段");
            }

            String reply = (String) response.get("reply");
            System.out.println("🤖 大模型返回: " + reply);

            // 5. 封装返回
            Map<String, String> output = new HashMap<>();
            output.put("output", reply);
            return objectMapper.writeValueAsString(output);

        } catch (Exception e) {
            throw new BizException(50000, "LLM 节点执行失败: " + e.getMessage());
        }
    }

    @Override
    public String getType() {
        return "llm";
    }
}