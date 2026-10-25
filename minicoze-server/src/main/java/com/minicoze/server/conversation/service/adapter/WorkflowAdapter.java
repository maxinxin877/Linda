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
import com.minicoze.server.workflow.vo.WorkflowDetailVO;

/**
 * {@link WorkflowPort} 实现：把核心 C 的 {@code WorkflowService} 查询结果映射成
 * 本模块的 {@link WorkflowMeta}。
 *
 * 数据来源走 {@code getWorkflowsByIds}（批量、只查需要的 id），不走
 * {@code listWorkflows}（那是全量，没绑工作流的 Agent 会白查一遍全表）。
 *
 * 🔴 两个必须在这里消化的缺口（已与 docs/19 的 Q3 对齐）：
 *
 * 1. {@code parameters} 没有权威来源：{@code workflow} 表只有 {@code definition}
 *    （画布 JSON），没有 {@code input_schema} 字段；{@code StartNodeExecutor} 也只
 *    {@code return inputData}，从不解析 start 节点的 {@code data}。所以一期只能给
 *    空 schema —— 模型知道有这个工作流可调，但不知道要传什么参数。**不要单方面
 *    从 definition 里猜参数**，那需要与核心 C 先对齐格式。
 *
 * 2. 「可用」口径里有 status 这一维，但 {@code getWorkflowsByIds} 返回的 map 里
 *    <b>没有 status 字段</b>，它只过滤了 {@code deletedAt}。而
 *    {@code workflow.status} 有 {@code draft / active / disabled} 三态。
 *    要拿到 status，只能改用 {@code getWorkflowDetail(id)}（返回 WorkflowDetailVO，
 *    带 status）逐条查 —— 代价是 N 次查询。这里用「批量取列表 + 逐条补 status」
 *    折中：只有确实有 id 时才发生，且量级是「一个 Agent 绑定的工作流数」，通常个位数。
 */
@Component
public class WorkflowAdapter implements WorkflowPort {

    private static final Logger log = LoggerFactory.getLogger(WorkflowAdapter.class);

    /** 空入参 schema。Q3 未关闭前，所有工作流都给这个 */
    private static final Map<String, Object> EMPTY_PARAMETERS =
            Map.of("type", "object", "properties", Map.of());

    /** 唯一允许下发的状态。draft / disabled 一律不下发——模型不该看到跑不起来的工作流 */
    private static final String STATUS_ACTIVE = "active";

    private final WorkflowService workflowService;
    private final ObjectMapper objectMapper;

    public WorkflowAdapter(WorkflowService workflowService, ObjectMapper objectMapper) {
        this.workflowService = workflowService;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<WorkflowMeta> listAvailable(List<Long> workflowIds) {
        // 🔴 空必须直接返回，不能退化成查全量
        if (workflowIds == null || workflowIds.isEmpty()) {
            return List.of();
        }

        List<Map<String, Object>> rawList = workflowService.getWorkflowsByIds(workflowIds);
        if (rawList == null || rawList.isEmpty()) {
            return List.of();
        }

        List<WorkflowMeta> result = new ArrayList<>(rawList.size());
        int skippedByStatus = 0;
        for (Map<String, Object> raw : rawList) {
            Long id = toLong(raw.get("id"));
            String code = toStr(raw.get("code"));
            if (id == null || code == null) {
                log.warn("[workflow-adapter] 工作流缺 id/code，跳过 id={} code={}", id, code);
                continue;
            }

            // getWorkflowsByIds 不给 status，这里补一次；补不到（对方接口异常）按不可用处理，
            // 宁可少下发一个也不下发跑不起来的——模型调了报错比看不见更糟
            String status = resolveStatus(id, raw);
            if (!STATUS_ACTIVE.equals(status)) {
                skippedByStatus++;
                log.debug("[workflow-adapter] 工作流非 active，不下发 id={} code={} status={}",
                        id, code, status);
                continue;
            }

            String name = toStr(raw.get("name"));
            String description = toStr(raw.get("description"));
            result.add(new WorkflowMeta(
                    id,
                    code,
                    name,
                    description,
                    // 🔴 这里刻意接 toParameters 而不是直接写 EMPTY_PARAMETERS：
                    //    核心 C 目前不返回 inputSchema，raw.get 得 null → 走空 schema 分支，
                    //    行为与写死 EMPTY_PARAMETERS 完全一致；但等核心 C 补上该字段
                    //    （Q3/Q-D）时，这里无需再改代码即可自动生效。
                    toParameters(resolveInputSchema(raw))));
        }

        log.info("[workflow-adapter] 工作流元数据 workflowIds={} 查到={} 可用={} 因状态跳过={}",
                workflowIds.size(), rawList.size(), result.size(), skippedByStatus);
        return result;
    }

    /**
     * 取工作流状态。
     *
     * 先从批量结果里找（将来核心 C 若在 {@code getWorkflowsByIds} 里补上 status，
     * 这里就不用再查，自动走快路径）；没有才逐条 {@code getWorkflowDetail} 补。
     *
     * @return 补不到时返回 null，调用方按「不可用」处理
     */
    private String resolveStatus(Long id, Map<String, Object> raw) {
        String fromBatch = toStr(raw.get("status"));
        if (fromBatch != null) {
            return fromBatch;
        }

        try {
            WorkflowDetailVO detail = workflowService.getWorkflowDetail(String.valueOf(id));
            return detail == null ? null : detail.status();
        } catch (Exception ex) {
            // 查不到详情（不存在/已删）就是不可用，不需要把异常抛给对话主链路
            log.warn("[workflow-adapter] 补查工作流状态失败，按不可用处理 id={}", id, ex);
            return null;
        }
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
}