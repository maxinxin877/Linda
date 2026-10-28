package com.minicoze.server.workflow.service.engine.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.model.BusinessException; // 🌟 保持你的包路径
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

    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;

    public LlmNodeExecutor(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.restTemplate = new RestTemplate();
    }

    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId) {
        try {
            String prompt = "";
            String systemPrompt = "";

            // 🌟 核心：使用你本地写死的模型名
            String modelName = "deepseek-v4.1-flash";

            if (node.getData() != null) {
                if (node.getData().has("userPrompt")) prompt = node.getData().get("userPrompt").asText();
                if (node.getData().has("systemPrompt")) systemPrompt = node.getData().get("systemPrompt").asText();
                // 如果前端画布硬要传 model，也没关系，可以覆盖
                if (node.getData().has("model")) modelName = node.getData().get("model").asText();
            }

            // 兜底：如果画布里没配 userPrompt，就把上游传过来的纯文本直接当 prompt
            if (prompt == null || prompt.isEmpty()) {
                prompt = inputData;
            }

            // 组装发给 Python 的请求体
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("message", prompt);
            requestBody.put("history", new ArrayList<>());
            requestBody.put("system_prompt", systemPrompt);
            requestBody.put("model", modelName);

            // 组装 Header 安全透传
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-Trace-Id", traceId);
            headers.set("X-Service-Token", System.getenv("AGENT_INTERNAL_TOKEN"));

            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

            // 🌟 调 Python 的地址
            String pythonUrl = "http://localhost:8000/ai/chat";
            System.out.println("🧠 LLM 节点正在请求 Python，Model: " + modelName + ", Prompt: " + prompt);

            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.postForObject(pythonUrl, entity, Map.class);

            if (response == null || !response.containsKey("reply")) {
                throw new BusinessException(50000, "Python 服务返回格式错误，缺少 reply 字段");
            }

            String reply = (String) response.get("reply");
            System.out.println("🤖 大模型返回: " + reply);

            // 封装返回给下一个节点
            Map<String, String> output = new HashMap<>();
            output.put("output", reply);
            return objectMapper.writeValueAsString(output);

        } catch (BusinessException e) {
            throw e; // 业务异常原样抛出
        } catch (Exception e) {
            throw new BusinessException(50000, "LLM 节点执行失败: " + e.getMessage());
        }
    }

    @Override
    public String getType() {
        return "llm";
    }
}