package com.minicoze.server.conversation.service.adapter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.model.agent.WorkflowMeta;
import com.minicoze.server.conversation.service.WorkflowPort;
import com.minicoze.server.workflow.service.WorkflowService;

/**
 * {@link WorkflowPort} 实现：把核心 C 的 {@code WorkflowService} 查询结果映射成
 * 本模块的 {@link WorkflowMeta}。
 *
 * 数据来源走 {@code getWorkflowsByIds}（批量、只查需要的 id），不走
 * {@code listWorkflows}（那是全量，没绑工作流的 Agent 会白查一遍全表）。
 *
 * 必须在这里消化的缺口（已与 docs/19 的 Q3 对齐）：
 *
 * {@code parameters} 没有权威来源：{@code workflow} 表只有 {@code definition}
 * （画布 JSON），没有 {@code input_schema} 字段；{@code StartNodeExecutor} 也只
 * {@code return inputData}，从不解析 start 节点的 {@code data}。所以一期只能给
 * 空 schema —— 模型知道有这个工作流可调，但不知道要传什么参数。**不要单方面
 * 从 definition 里猜参数**，那需要与核心 C 先对齐格式。
 *
 * status 判断不在这里做（10-27 修正）：本类曾用「批量取列表 + 逐条
 * {@code getWorkflowDetail} 补 status」来判断可用性，那是错的重复校验。核心 C 的
 * {@code getWorkflowsByIds} 已在 SQL 层 {@code eq(status,"active").isNull(deletedAt)}，
 * 出口只有 active 且未软删——再查一遍 status 等于用 N 次查询验证一个已被保证的
 * 前提，且把「哪些状态可用」这条业务规则在两侧各写一遍（正是 docs/18 §7.3 要防的
 * 重复定义）。现在改为：核心 C 给什么就下发什么，「可用」的判定权归核心 C。
 */
@Component
public class WorkflowAdapter implements WorkflowPort {

    private static final Logger log = LoggerFactory.getLogger(WorkflowAdapter.class);

    /** 空入参 schema。Q3 未关闭前，所有工作流都给这个 */
    private static final Map<String, Object> EMPTY_PARAMETERS =
            Map.of("type", "object", "properties", Map.of());

    private final WorkflowService workflowService;
    private final ObjectMapper objectMapper;

    public WorkflowAdapter(WorkflowService workflowService, ObjectMapper objectMapper) {
        this.workflowService = workflowService;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<WorkflowMeta> listAvailable(List<Long> workflowIds) {
        // 空必须直接返回，不能退化成查全量
        if (workflowIds == null || workflowIds.isEmpty()) {
            return List.of();
        }

        List<Map<String, Object>> rawList = workflowService.getWorkflowsByIds(workflowIds);
        if (rawList == null || rawList.isEmpty()) {
            return List.of();
        }

        List<WorkflowMeta> result = new ArrayList<>(rawList.size());
        for (Map<String, Object> raw : rawList) {
            Long id = toLong(raw.get("id"));
            String code = toStr(raw.get("code"));
            if (id == null || code == null) {
                log.warn("[workflow-adapter] 工作流缺 id/code，跳过 id={} code={}", id, code);
                continue;
            }

            // 不再判断 status：核心 C 的 getWorkflowsByIds 已在 SQL 层过滤
            //    eq(status,"active").isNull(deletedAt)，返回的都是可用工作流。
            //    这里再判一次就是重复校验 + 把对方的业务规则抄一份（见类注释）。

            String name = toStr(raw.get("name"));
            String description = toStr(raw.get("description"));
            result.add(new WorkflowMeta(
                    id,
                    code,
                    name,
                    description,
                    // 这里刻意接 toParameters 而不是直接写 EMPTY_PARAMETERS：
                    //    核心 C 目前不返回 inputSchema，raw.get 得 null → 走空 schema 分支，
                    //    行为与写死 EMPTY_PARAMETERS 完全一致；但等核心 C 补上该字段
                    //    （Q3/Q-D）时，这里无需再改代码即可自动生效。
                    toParameters(resolveInputSchema(raw)),
                    toInteger(raw.get("versionNo"))));

        }

        log.info("[workflow-adapter] 工作流元数据 workflowIds={} 查到={} 下发={}",
                workflowIds.size(), rawList.size(), result.size());
        return result;
    }

    /**
     * 从批量查询结果里取工作流入参 schema。
     *
     * 核心 C 当前**不返回**该字段（`workflow` 表无 `input_schema` 列，见 Q3/Q-D），
     * 所以这里恒为 null → 调用方走空 schema。写法上兼容两种可能的键名
     * （`inputSchema` / `parameters`），以及未来可能改成直接给 Map 或 JSON 串的形态，
     * 这样核心 C 落地时本类无需再改。
     */
    private Object resolveInputSchema(Map<String, Object> raw) {
        Object schema = raw.get("inputSchema");
        if (schema == null) {
            // 兼容对方将来沿用 parameters 这个键名
            schema = raw.get("parameters");
        }
        return schema;
    }

    /**
     * 把 parameters 规整成 {@code Map<String,Object>}。
     *
     * 当前恒为空 schema（核心 C 未返回 inputSchema，Q3 未关闭），但保留完整解析逻辑：
     * 核心 C 补上后，只要它能出现在 {@code resolveInputSchema} 的两个键名之一，
     * 这里就自动生效，不用重写转换。
     */
    private Map<String, Object> toParameters(Object raw) {
        if (raw == null) {
            return EMPTY_PARAMETERS;
        }
        if (raw instanceof Map<?, ?> map) {
            return map.isEmpty() ? EMPTY_PARAMETERS : convert(map);
        }
        if (raw instanceof JsonNode node) {
            if (node.isNull() || node.isMissingNode() || node.isEmpty()) {
                return EMPTY_PARAMETERS;
            }
            return node.isObject() ? convert(node) : EMPTY_PARAMETERS;
        }
        if (raw instanceof String text && !text.isBlank()) {
            try {
                JsonNode parsed = objectMapper.readTree(text);
                if (parsed != null && parsed.isObject() && !parsed.isEmpty()) {
                    return convert(parsed);
                }
            } catch (Exception ex) {
                log.warn("[workflow-adapter] parameters 字符串解析失败，按空 schema 处理", ex);
            }
        }
        return EMPTY_PARAMETERS;
    }

    private Map<String, Object> convert(Object source) {
        try {
            Map<String, Object> map = objectMapper.convertValue(
                    source, new TypeReference<Map<String, Object>>() {});
            return map == null || map.isEmpty() ? EMPTY_PARAMETERS : map;
        } catch (Exception ex) {
            log.warn("[workflow-adapter] parameters 转 Map 失败，按空 schema 处理", ex);
            return EMPTY_PARAMETERS;
        }
    }

    private static Long toLong(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Long l) {
            return l;
        }
        if (v instanceof Number n) {
            return n.longValue();
        }
        String s = v.toString().trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(s);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String toStr(Object v) {
        if (v == null) {
            return null;
        }
        String s = v.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static Integer toInteger(Object v) {
        if (v instanceof Number n) return n.intValue();
        if (v == null || v.toString().isBlank()) return null;
        try { return Integer.valueOf(v.toString().trim()); }
        catch (NumberFormatException ex) { return null; }
    }
}
