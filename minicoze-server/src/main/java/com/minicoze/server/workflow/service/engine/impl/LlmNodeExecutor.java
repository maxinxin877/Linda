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
            // 🌟 此时传入的 inputData 已经是经过变量替换的节点 data JSON
            // 例如：{"model":"deepseek-v4-pro", "userPrompt":"北京的天气如何？"}
            String prompt = inputData;

            try {
                // 用 Jackson 解析传进来的 JSON 字符串
                JsonNode dataNode = objectMapper.readTree(inputData);
                if (dataNode.has("userPrompt")) {
                    prompt = dataNode.get("userPrompt").asText();
                }
            } catch (Exception e) {
                // 如果解析失败，说明它不是个 JSON，那就直接把 inputData 当 prompt 使用
                System.out.println("⚠️ 无法解析节点配置 JSON，直接使用原始字符串作为 Prompt");
            }

            // 组装发给 Python 的请求体
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("message", prompt);
            requestBody.put("history", new ArrayList<>());

            // 组装 Header
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-Trace-Id", traceId);
            headers.set("X-Service-Token", System.getenv("AGENT_INTERNAL_TOKEN"));

            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

            // 调用 Python 的 /ai/chat 接口
            String pythonUrl = "http://localhost:8000/ai/chat";
            System.out.println("🧠 LLM 节点正在请求 Python 大模型服务，Prompt: " + prompt);

            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.postForObject(pythonUrl, entity, Map.class);

            if (response == null || !response.containsKey("reply")) {
                throw new BizException(50000, "Python 服务返回格式错误，缺少 reply 字段");
            }

            String reply = (String) response.get("reply");
            System.out.println("🤖 大模型返回: " + reply);

            // 返回给下一个节点（注意：按照契约，把大模型回复封装进 "output" 字段）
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