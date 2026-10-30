package com.minicoze.server.workflow.service.engine.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.service.engine.NodeExecutor;

import com.minicoze.server.knowledge.service.RetrieverService;
import com.minicoze.server.knowledge.dto.RetrieveDTO;
import com.minicoze.server.knowledge.vo.RetrieveResultVO;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class KnowledgeNodeExecutor implements NodeExecutor {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeNodeExecutor.class);

    private final ObjectMapper objectMapper;
    private final RetrieverService retrieverService;

    public KnowledgeNodeExecutor(ObjectMapper objectMapper, RetrieverService retrieverService) {
        this.objectMapper = objectMapper;
        this.retrieverService = retrieverService;
    }

    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId) {
        try {
            String query = inputData;
            String kbId = "";

            JsonNode dataNode = objectMapper.readTree(inputData);
            if (dataNode.has("query")) {
                query = dataNode.get("query").asText();
            }
            if (dataNode.has("kbId")) {
                kbId = dataNode.get("kbId").asText();
            }

            Long agentIdVal = 1001L;
            try {
                if (dataNode.hasNonNull("agentId")) {
                    agentIdVal = Long.valueOf(dataNode.get("agentId").asText());
                }
            } catch (Exception ignored) {
                log.warn("解析 agentId 失败，使用默认值 1001L", ignored);
            }

            log.info("📚 知识库节点正在进程内调用检索，KB_ID: {}, 查询词: {}, TraceId: {}", kbId, query, traceId);

            List<String> kbIds = (kbId != null && !kbId.isEmpty()) ? List.of(kbId) : null;

            RetrieveDTO request = new RetrieveDTO(
                    query,
                    kbIds,
                    5,
                    0.7,
                    agentIdVal,
                    null
            );

            RetrieveResultVO resultVO = retrieverService.retrieve(request);

            StringBuilder knowledgeText = new StringBuilder();

            if (resultVO != null && resultVO.hits() != null && !resultVO.hits().isEmpty()) {
                for (var hit : resultVO.hits()) {
                    knowledgeText.append("【知识库命中】\n")
                            .append(hit.content()).append("\n\n");
                }
            }

            if (knowledgeText.isEmpty()) {
                knowledgeText.append("未检索到相关知识。");
            }

            log.info("📚 知识库检索完成，命中段落数: {}, TraceId: {}",
                    (resultVO != null ? resultVO.returnedCount() : 0), traceId);

            Map<String, String> output = new HashMap<>();
            output.put("output", knowledgeText.toString());
            return objectMapper.writeValueAsString(output);

        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("知识库节点执行失败, traceId: {}", traceId, e);
            // 🌟 这里原来写了 50000，现已替换
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "知识库节点执行失败: " + e.getMessage());
        }
    }

    @Override
    public String getType() {
        return "knowledge";
    }
}