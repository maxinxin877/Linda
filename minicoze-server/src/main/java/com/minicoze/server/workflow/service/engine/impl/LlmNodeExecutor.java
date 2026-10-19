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
            // 1. 解析上游传来的数据（如果是 JSON，提取 text 字段）
            String prompt = inputData;
            try {
                JsonNode inputNode = objectMapper.readTree(inputData);
                if (inputNode.has("text")) {
                    prompt = inputNode.get("text").asText();
                }
            } catch (Exception ignored) {
                // 如果解析失败，说明不是 JSON 字符串，就直接用原文
            }

            // 2. 组装发给 Python 的请求体
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("message", prompt);
            requestBody.put("history", new ArrayList<>());

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

            // 3. 调用 Python 的 /ai/chat 接口
            String pythonUrl = "http://localhost:8000/ai/chat";
            System.out.println("🧠 LLM 节点正在请求 Python 大模型服务，Prompt: " + prompt);

            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.postForObject(pythonUrl, entity, Map.class);

            if (response == null || !response.containsKey("reply")) {
                throw new BizException(50000, "Python 服务返回格式错误，缺少 reply 字段");
            }

            String reply = (String) response.get("reply");
            System.out.println("🤖 大模型返回: " + reply);

            // 4. 返回给下一个节点
            Map<String, String> output = new HashMap<>();
            output.put("llm_reply", reply);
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