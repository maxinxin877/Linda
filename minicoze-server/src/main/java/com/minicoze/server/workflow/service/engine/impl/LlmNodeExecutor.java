package com.minicoze.server.workflow.service.engine.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.model.BusinessException; // 🌟 已修改为你的正确路径
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.service.engine.NodeExecutor;

// 🌟 引入陈睿的 Service 和 VO
import com.minicoze.server.modelmanagement.service.ModelGatewayService;
import com.minicoze.server.modelmanagement.vo.ModelCredentialsVO;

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

    // 🌟 构造函数注入陈睿的模型网关服务
    private final ModelGatewayService modelGatewayService;

    public LlmNodeExecutor(ObjectMapper objectMapper, ModelGatewayService modelGatewayService) {
        this.objectMapper = objectMapper;
        this.restTemplate = new RestTemplate();
        this.modelGatewayService = modelGatewayService;
    }

    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId) {
        try {
            String prompt = "";
            String systemPrompt = "";
            String modelConfigIdStr = "";

            if (node.getData() != null) {
                if (node.getData().has("userPrompt")) prompt = node.getData().get("userPrompt").asText();
                if (node.getData().has("systemPrompt")) systemPrompt = node.getData().get("systemPrompt").asText();
                // 🌟 前端画布上以后传的必须是模型配置的 ID
                if (node.getData().has("modelConfigId")) modelConfigIdStr = node.getData().get("modelConfigId").asText();
            }

            if (prompt == null || prompt.isEmpty()) {
                prompt = inputData;
            }

            if (modelConfigIdStr == null || modelConfigIdStr.isEmpty()) {
                throw new BusinessException(40000, "LLM节点未配置模型ID (modelConfigId)");
            }

            // 🌟 核心：调用陈睿的服务获取凭证（每次调用前取，用完即弃）
            Long modelConfigId = Long.parseLong(modelConfigIdStr);
            ModelCredentialsVO cred = modelGatewayService.credentials(modelConfigId);

            if (cred == null || cred.apiKey() == null) {
                throw new BusinessException(50000, "获取模型配置失败，API Key 为空");
            }

            // 组装发给 Python 的请求体
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("message", prompt);
            requestBody.put("history", new ArrayList<>());
            requestBody.put("system_prompt", systemPrompt);

            // 🌟 使用陈睿返回的真实动态模型名
            requestBody.put("model", cred.modelName());

            // 组装 Header 安全透传
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-Trace-Id", traceId);
            headers.set("X-Service-Token", System.getenv("AGENT_INTERNAL_TOKEN"));

            // 🔴 核心提醒：绝对不要在这里 System.out.println 打印 cred.apiKey()
            System.out.println("🧠 LLM 节点正在请求 Python，Model: " + cred.modelName() + ", ConfigId: " + modelConfigId);

            // 🌟 如果 Python 那边需要 apiKey 和 baseUrl 去调大模型，你需要透传过去
            // （具体取决于你 Python 代码怎么写的，如果 Python 需要，就放进 Header 或 Body 里）
            headers.set("X-Model-Api-Key", cred.apiKey());
            headers.set("X-Model-Base-Url", cred.baseUrl());

            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

            // 这里的 pythonUrl 依然是你 Python FastAPI 的地址
            String pythonUrl = "http://localhost:8000/ai/chat";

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
            throw e;
        } catch (Exception e) {
            throw new BusinessException(50000, "LLM 节点执行失败: " + e.getMessage());
        }
    }

    @Override
    public String getType() {
        return "llm";
    }
}