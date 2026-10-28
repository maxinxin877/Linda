package com.minicoze.server.workflow.service.engine.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.service.engine.NodeExecutor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 知识库节点执行器。
 *
 * 🌟 架构升级说明：已彻底移除 RestTemplate 的本地 HTTP 自调用（去 HTTP 化）。
 * 🚧 当前状态：由于核心 B (KnowledgeService) 的代码尚未合并至 main，
 * 暂时使用 Mock 数据。等其合并后，直接将构造注入的注释解开，替换 Mock 逻辑即可。
 */
@Component
public class KnowledgeNodeExecutor implements NodeExecutor {

    private final ObjectMapper objectMapper;

    // TODO: 等核心 B 合并 main 后，解开下行注释
    // private final KnowledgeService knowledgeService;

    public KnowledgeNodeExecutor(ObjectMapper objectMapper
                                 // TODO: 等核心 B 合并 main 后，解开下行参数
                                 // , KnowledgeService knowledgeService
    ) {
        this.objectMapper = objectMapper;
        // this.knowledgeService = knowledgeService;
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

            System.out.println("📚 知识库节点正在执行，KB_ID: " + kbId + ", 查询词: " + query);

            // 🌟 核心变化：这里没有 HTTP 请求了！

            // ======== 过渡期 Mock 逻辑（等待核心B） ========
            StringBuilder knowledgeText = new StringBuilder();
            knowledgeText.append("【模拟知识库】\n");
            knowledgeText.append("关于“").append(query).append("”的解答：这是核心 B 尚未合并时的测试数据。");
            // ===============================================

            // TODO: 核心 B 合并后，删掉上面的 Mock 逻辑，换成真实调用：
            /*
            RetrieveRequestDTO request = new RetrieveRequestDTO();
            request.setQuery(query);
            if (kbId != null && !kbId.isEmpty()) {
                request.setKbIds(List.of(kbId));
            }
            List<HitVO> hits = knowledgeService.retrieve(request, traceId).getData();
            StringBuilder knowledgeText = new StringBuilder();
            if (hits != null) {
                for (HitVO hit : hits) {
                    knowledgeText.append("【文档: ").append(hit.getDocumentName()).append("】\n")
                                 .append(hit.getContent()).append("\n\n");
                }
            }
            */

            if (knowledgeText.length() == 0) {
                knowledgeText.append("未检索到相关知识。");
            }

            System.out.println("📚 知识库检索完成。");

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