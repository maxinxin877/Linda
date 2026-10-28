package com.minicoze.server.workflow.service.engine.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.model.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.service.engine.NodeExecutor;

import com.minicoze.server.knowledge.service.RetrieverService;
import com.minicoze.server.knowledge.dto.RetrieveDTO;
import com.minicoze.server.knowledge.vo.RetrieveResultVO;
import com.minicoze.server.knowledge.vo.HitVO; // 假设他的命中项叫 HitVO

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class KnowledgeNodeExecutor implements NodeExecutor {

    private final ObjectMapper objectMapper;
    private final RetrieverService retrieverService;

    public KnowledgeNodeExecutor(ObjectMapper objectMapper, RetrieverService retrieverService) {
        this.objectMapper = objectMapper;
        this.retrieverService = retrieverService;
    }

    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId) {
        try {
            // 1. 解析前端配置的 query 和 kbId
            String query = inputData;
            String kbId = "";

            JsonNode dataNode = objectMapper.readTree(inputData);
            if (dataNode.has("query")) {
                query = dataNode.get("query").asText();
            }
            if (dataNode.has("kbId")) {
                kbId = dataNode.get("kbId").asText();
            }

            System.out.println("📚 知识库节点正在进程内调用检索，KB_ID: " + kbId + ", 查询词: " + query);

            // 2. 组装他的 RetrieveDTO (因为他用的是 record，必须用构造函数)
            // 参数顺序：query, kbIds, topK, minScore, agentId, conversationId
            List<String> kbIds = (kbId != null && !kbId.isEmpty()) ? List.of(kbId) : null;

            RetrieveDTO request = new RetrieveDTO(
                    query,
                    kbIds,
                    5,          // topK
                    0.5,        // minScore (你之前用的是 0.5，如果他想默认 0.7 你可以改)
                    null,       // agentId (工作流里如果没有就传 null)
                    null        // conversationId (工作流里如果没有就传 null)
            );

            // 3. 直接进程内调用
            RetrieveResultVO resultVO = retrieverService.retrieve(request);

            // 4. 解析结果拼接文本
            StringBuilder knowledgeText = new StringBuilder();

            // 因为 VO 也是 record，直接用 resultVO.hits() 获取
            if (resultVO != null && resultVO.hits() != null && !resultVO.hits().isEmpty()) {
                for (var hit : resultVO.hits()) {
                    // ⚠️ 注意：这里假设他的 HitVO 里面有 content() 方法
                    // 如果你按住 Ctrl 点进 HitVO 发现字段叫 text 或者别的，请把 content() 换成对应的
                    knowledgeText.append("【知识库命中】\n")
                            .append(hit.content()).append("\n\n");
                }
            }

            if (knowledgeText.isEmpty()) {
                knowledgeText.append("未检索到相关知识。");
            }

            System.out.println("📚 知识库检索完成，命中段落数: " + (resultVO != null ? resultVO.returnedCount() : 0));

            // 5. 封装输出给下游的节点
            Map<String, String> output = new HashMap<>();
            output.put("output", knowledgeText.toString());
            return objectMapper.writeValueAsString(output);

        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(50000, "知识库节点执行失败: " + e.getMessage());
        }
    }

    @Override
    public String getType() {
        return "knowledge";
    }
}