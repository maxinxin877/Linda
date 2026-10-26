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
import java.util.List;
import java.util.Map;

/**
 * TODO: 待核心 B 的 KnowledgeService 合并进主干后，将当前 RestTemplate HTTP 调用
 * 改为 @Autowired 注入 KnowledgeService 进行进程内调用，以提升性能。
 */
@Component
public class KnowledgeNodeExecutor implements NodeExecutor {

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    public KnowledgeNodeExecutor(ObjectMapper objectMapper) {
        this.restTemplate = new RestTemplate();
        this.objectMapper = objectMapper;
    }

    @SuppressWarnings("unchecked")
    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId) {
        try {
            // 1. 解析前端配置的 query（已被变量引擎替换成真实问题）和 kbId
            String query = inputData;
            String kbId = "";

            JsonNode dataNode = objectMapper.readTree(inputData);
            if (dataNode.has("query")) {
                query = dataNode.get("query").asText();
            }
            if (dataNode.has("kbId")) {
                kbId = dataNode.get("kbId").asText();
            }

            System.out.println("📚 知识库节点正在请求核心B检索，KB_ID: " + kbId + ", 查询词: " + query);

            // 2. 组装请求 URL 和 Body
            String bUrl = "http://localhost:8081/api/knowledge/retrieve";

            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("query", query);

            // 如果传了 kbId，就放进数组里
            if (kbId != null && !kbId.isEmpty()) {
                List<String> kbIds = new ArrayList<>();
                kbIds.add(kbId);
                requestBody.put("kbIds", kbIds);
            }
            requestBody.put("topK", 5);
            requestBody.put("minScore", 0.5); // 默认阈值，你可以从 node.data 里读

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-Trace-Id", traceId); // 关键：透传全链路追踪

            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

            // 3. 发送请求给核心 B
            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.postForObject(bUrl, entity, Map.class);

            // 4. 解析核心 B 的返回结果，提取文本
            StringBuilder knowledgeText = new StringBuilder();

            if (response != null && response.containsKey("data")) {
                Map<String, Object> data = (Map<String, Object>) response.get("data");
                if (data.containsKey("hits")) {
                    List<Map<String, Object>> hits = (List<Map<String, Object>>) data.get("hits");
                    for (Map<String, Object> hit : hits) {
                        String content = (String) hit.get("content");
                        String docName = (String) hit.get("documentName");
                        knowledgeText.append("【文档: ").append(docName).append("】\n").append(content).append("\n\n");
                    }
                }
            }

            if (knowledgeText.length() == 0) {
                knowledgeText.append("未检索到相关知识。");
            }

            System.out.println("📚 知识库检索完成，命中段落数: " + (knowledgeText.length() > 20 ? "大于0" : "0"));

            // 5. 封装输出给下游的节点
            Map<String, String> output = new HashMap<>();
            output.put("output", knowledgeText.toString());
            return objectMapper.writeValueAsString(output);

        } catch (Exception e) {
            throw new BusinessException(50000, "知识库节点执行失败: " + e.getMessage());
        }
    }

    @Override
    public String getType() {
        return "knowledge";
    }
}