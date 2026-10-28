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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/**
 * LLM 大模型节点执行器。
 *
 * TODO: 待陈睿的“模型配置管理模块”合并入主干后：
 * 1. 通过构造函数注入 ModelConfigService。
 * 2. 调用其接口获取动态的 pythonUrl、modelName 和 apiKey，移除硬编码。
 */
@Component
public class LlmNodeExecutor implements NodeExecutor {

    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;

    // TODO: 等陈睿合并代码后，解开下行注释
    // private final ModelConfigService modelConfigService;

    public LlmNodeExecutor(ObjectMapper objectMapper
                           // TODO: 等陈睿合并代码后，解开下行参数
                           // , ModelConfigService modelConfigService
    ) {
        this.objectMapper = objectMapper;
        this.restTemplate = new RestTemplate(); // 建议以后换成注入统一的 RestTemplate Bean
        // this.modelConfigService = modelConfigService;
    }

    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId) {
        try {
            String prompt = "";
            String systemPrompt = "";

            // 🌟 过渡期的默认值（写死部分，等陈睿模块接进来后动态获取）
            String modelName = "deepseek-v4.1-flash";
            String pythonUrl = "http://localhost:8000/ai/chat";

            if (node.getData() != null) {
                if (node.getData().has("userPrompt")) prompt = node.getData().get("userPrompt").asText();
                if (node.getData().has("systemPrompt")) systemPrompt = node.getData().get("systemPrompt").asText();
                if (node.getData().has("model")) modelName = node.getData().get("model").asText();
            }

            // TODO: 陈睿模块接进来后，应该由这里去拿配置，而不是写死
            // ModelConfigDTO config = modelConfigService.getConfig(modelName);
            // String realModel = config.getModelName();
            // String realUrl = config.getUrl();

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

        } catch (Exception e) {
            throw new BusinessException(50000, "LLM 节点执行失败: " + e.getMessage());
        }
    }

    @Override
    public String getType() {
        return "llm";
    }
}