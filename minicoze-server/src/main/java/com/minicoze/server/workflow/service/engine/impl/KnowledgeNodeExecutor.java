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

/**
 * 知识库检索节点。
 *
 * <p>配置来源一律以 {@code node.data} 为准：引擎执行前已经把 data 里的
 * {@code {{node.field}}} 替换成真实值，所以这里拿到的就是「用户配的值」。
 * 一期读的是 {@code inputData}（上游输出），导致面板里填的 kbId / query /
 * topK / minScore 全部不生效 —— 用户配了知识库却检索不到，问题不在知识库模块。
 *
 * <p>{@code agentId} 是可选上下文：有 Agent 时能吃绑定行上的检索参数，也能把
 * agent_id 写进检索流水；编辑器里直接运行时为 null，此时按 kbId 直接检索即可
 * （知识库模块的检索接口本身就支持「只传 kbIds」：kbIds 与 agentId 至少传一个）。
 * 因此这里绝不硬编码一个假的 agentId —— 那会把越权检索和错误归因一起写进库里。
 */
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
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
        try {
            JsonNode data = node.getData();
            JsonNode upstream = readUpstream(inputData);

            String kbId = firstText(data, "kbId", upstream, "kbId");
            if (isBlank(kbId)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "知识库节点未选择知识库（kbId 为空），请在节点配置里选择知识库");
            }

            String query = firstText(data, "query", upstream, "query");
            if (isBlank(query)) {
                query = text(upstream, "text");
            }
            if (isBlank(query)) {
                // 兜底沿用旧行为：没配检索问题时，用上游原文当查询词
                query = inputData;
            }
            if (isBlank(query)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "知识库节点的检索问题为空");
            }

            Integer topK = firstInt(data, "topK", upstream, "topK");
            Double minScore = firstDouble(data, "minScore", upstream, "minScore");

            Long agentIdVal = resolveAgentId(agentId, upstream);

            log.info("知识库节点开始检索 KB_ID: {}, topK: {}, minScore: {}, agentId: {}, traceId: {}",
                    kbId, topK, minScore, agentIdVal, traceId);

            // topK / minScore 传 null 表示「不指定」，由知识库模块按 绑定行 > 库级配置 > 全局默认 解析。
            // 一期写死 5 / 0.7：0.7 比全局默认 0.35 严一倍，是「配了知识库却没有命中」的常见原因。
            RetrieveDTO request = new RetrieveDTO(
                    query,
                    List.of(kbId.trim()),
                    topK,
                    minScore,
                    agentIdVal == null ? null : String.valueOf(agentIdVal),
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

            log.info("知识库节点检索完成，命中段落数: {}, traceId: {}",
                    (resultVO != null ? resultVO.returnedCount() : 0), traceId);

            Map<String, String> output = new HashMap<>();
            output.put("output", knowledgeText.toString());
            return objectMapper.writeValueAsString(output);

        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("知识库节点执行失败, traceId: {}", traceId, e);
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "知识库节点执行失败: " + e.getMessage());
        }
    }

    /**
     * agentId 取值顺序：运行上下文 > 上游输出。
     * 格式非法直接报错，不静默回落 —— 回落会让检索变成「无 Agent 过滤」，越权且难排查。
     */
    private Long resolveAgentId(String agentId, JsonNode upstream) {
        String raw = isBlank(agentId) ? text(upstream, "agentId") : agentId;
        if (isBlank(raw)) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "知识库节点 agentId 格式非法: " + raw);
        }
    }

    /** 上游输出可能是纯文本（如 start 直接接 knowledge），解析失败按「无上游对象」处理 */
    private JsonNode readUpstream(String inputData) {
        if (isBlank(inputData)) {
            return null;
        }
        try {
            JsonNode parsed = objectMapper.readTree(inputData);
            return (parsed != null && parsed.isObject()) ? parsed : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String firstText(JsonNode primary, String field, JsonNode fallback, String fallbackField) {
        String value = text(primary, field);
        return value != null ? value : text(fallback, fallbackField);
    }

    private static Integer firstInt(JsonNode primary, String field, JsonNode fallback, String fallbackField) {
        Integer value = intValue(primary, field);
        return value != null ? value : intValue(fallback, fallbackField);
    }

    private static Double firstDouble(JsonNode primary, String field, JsonNode fallback, String fallbackField) {
        Double value = doubleValue(primary, field);
        return value != null ? value : doubleValue(fallback, fallbackField);
    }

    /**
     * 读字符串字段。
     *
     * <p>kbId 这类雪花 ID 必须按字符串传：JS 的 number 在 2^53 以上会丢精度，
     * 前端若用 {@code input[type=number]} + Number() 拼 ID，写进画布的就是被四舍五入过的值，
     * 表现为「知识库明明存在却报 44001」。这里 asText() 对数字节点也成立，
     * 但精度问题只能由前端改成字符串输入 / 下拉来解决。
     */
    private static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText();
        return isBlank(text) ? null : text.trim();
    }

    private static Integer intValue(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (value.isNumber()) {
            return value.asInt();
        }
        try {
            return Integer.valueOf(value.asText().trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Double doubleValue(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (value.isNumber()) {
            return value.asDouble();
        }
        try {
            return Double.valueOf(value.asText().trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    @Override
    public String getType() {
        return "knowledge";
    }
}
