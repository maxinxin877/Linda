package com.minicoze.server.workflow.service.impl;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.constant.JsonNodeUtils;
import com.minicoze.server.common.constant.LocalTimeUtils;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.entity.WorkflowEntity;
import com.minicoze.server.workflow.entity.WorkflowRunEntity;
import com.minicoze.server.workflow.entity.WorkflowRunNodeEntity;
import com.minicoze.server.workflow.mapper.WorkflowMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunNodeMapper;
import com.minicoze.server.workflow.service.WorkflowRunQueryService;
import com.minicoze.server.workflow.vo.WorkflowRunNodeVO;
import com.minicoze.server.workflow.vo.WorkflowRunSummaryVO;
import com.minicoze.server.workflow.vo.WorkflowRunVO;

/**
 * 链路钻取：工作流运行明细查询实现。
 *
 * 节点用一次 in 查询批量取回再按 runId 分组，避免每次运行查一次（N+1）。
 * 工作流名单独回查且允许为 null：工作流被删后历史链路仍要能看，
 * 所以不做 join 过滤，也不因为名字缺失而丢运行记录。
 */
@Service
public class WorkflowRunQueryServiceImpl implements WorkflowRunQueryService {

    private final WorkflowRunMapper runMapper;
    private final WorkflowRunNodeMapper nodeMapper;
    private final WorkflowMapper workflowMapper;
    private final ObjectMapper objectMapper;

    public WorkflowRunQueryServiceImpl(WorkflowRunMapper runMapper,
            WorkflowRunNodeMapper nodeMapper,
            WorkflowMapper workflowMapper,
            ObjectMapper objectMapper) {
        this.runMapper = runMapper;
        this.nodeMapper = nodeMapper;
        this.workflowMapper = workflowMapper;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<WorkflowRunVO> listByTraceId(String traceId) {
        if (traceId == null || traceId.isBlank()) {
            return List.of();
        }
        List<WorkflowRunEntity> runs = runMapper.selectList(
                new LambdaQueryWrapper<WorkflowRunEntity>()
                        .eq(WorkflowRunEntity::getTraceId, traceId)
                        .orderByAsc(WorkflowRunEntity::getStartedAt)
                        .orderByAsc(WorkflowRunEntity::getId));
        if (runs.isEmpty()) {
            return List.of();
        }
        Map<Long, List<WorkflowRunNodeEntity>> nodesByRun = loadNodes(runs);
        Map<Long, String> workflowNames = loadWorkflowNames(runs);

        List<WorkflowRunVO> result = new ArrayList<>(runs.size());
        for (WorkflowRunEntity run : runs) {
            List<WorkflowRunNodeEntity> nodes =
                    nodesByRun.getOrDefault(run.getId(), List.of());
            List<WorkflowRunNodeVO> nodeVOs = new ArrayList<>(nodes.size());
            for (WorkflowRunNodeEntity n : nodes) {
                nodeVOs.add(new WorkflowRunNodeVO(
                        n.getId(),
                        n.getNodeId(),
                        n.getNodeType(),
                        n.getStatus(),
                        n.getDurationMs(),
                        JsonNodeUtils.unwrapTextual(n.getInput(), objectMapper),
                        JsonNodeUtils.unwrapTextual(n.getOutput(), objectMapper),
                        n.getErrorMessage(),
                        LocalTimeUtils.format(n.getStartedAt()),
                        LocalTimeUtils.format(n.getEndedAt())));
            }
            result.add(new WorkflowRunVO(
                    run.getId(),
                    run.getWorkflowId(),
                    run.getWorkflowId() == null ? null : workflowNames.get(run.getWorkflowId()),
                    run.getStatus(),
                    run.getToolCallId(),
                    run.getMessageId(),
                    JsonNodeUtils.unwrapTextual(run.getInput(), objectMapper),
                    JsonNodeUtils.unwrapTextual(run.getOutput(), objectMapper),
                    run.getErrorMessage(),
                    elapsedMs(run),
                    LocalTimeUtils.format(run.getStartedAt()),
                    LocalTimeUtils.format(run.getEndedAt()),
                    nodeVOs));
        }
        return result;
    }

    /**
     * 列表允许的状态取值。只认执行侧真正会写的三种，
     * 多一个值就意味着前端"筛选了却查不到"，等于埋一个静默失效的筛选项。
     */
    private static final Set<String> LISTABLE_STATUS = Set.of("running", "success", "failed");

    /** 系统内置工作流的 created_by：与 getEntityOrThrow 的放行口径保持一致 */
    private static final long SYSTEM_OWNER = 0L;

    @Override
    public Map<String, Object> listRuns(Long currentUserId, String workflowId, String status,
                                        int page, int pageSize) {
        if (currentUserId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或令牌无效");
        }
        int safePage = page < 1 ? 1 : page;
        int safeSize = pageSize < 1 ? 20 : Math.min(pageSize, 100);

        Long filterWorkflowId = parseOptionalId(workflowId, "workflowId");
        String filterStatus = normalizeStatus(status);

        // 归属反推：workflow_run 没有 user_id 列，只能先拿到"我名下的工作流"再 in 过滤。
        // 另一种写法是 inSql 子查询，但那会把归属规则散进 SQL 字符串，
        // 详情接口改口径时列表不会跟着改 —— 宁可多一次按主键的轻查询。
        List<Long> ownedIds = ownedWorkflowIds(currentUserId);
        if (filterWorkflowId != null) {
            if (!ownedIds.contains(filterWorkflowId)) {
                // 别人的工作流：按"查不到"处理，不暴露它是否存在（与详情接口 40400 同口径）
                return emptyPage(safePage, safeSize);
            }
            ownedIds = List.of(filterWorkflowId);
        }
        if (ownedIds.isEmpty()) {
            return emptyPage(safePage, safeSize);
        }

        LambdaQueryWrapper<WorkflowRunEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.in(WorkflowRunEntity::getWorkflowId, ownedIds);
        if (filterStatus != null) {
            wrapper.eq(WorkflowRunEntity::getStatus, filterStatus);
        }
        // 倒序 + id 兜底：同一毫秒内多次运行时，只按时间排会让翻页前后跳记录
        wrapper.orderByDesc(WorkflowRunEntity::getStartedAt)
                .orderByDesc(WorkflowRunEntity::getId);

        Page<WorkflowRunEntity> result = runMapper.selectPage(Page.of(safePage, safeSize), wrapper);
        List<WorkflowRunSummaryVO> rows = new ArrayList<>(result.getRecords().size());
        // 工作流名一次批量取，避免每行回查一次
        Map<Long, String> names = loadWorkflowNames(result.getRecords());
        for (WorkflowRunEntity run : result.getRecords()) {
            rows.add(new WorkflowRunSummaryVO(
                    run.getId(),
                    run.getWorkflowId(),
                    run.getWorkflowId() == null ? null : names.get(run.getWorkflowId()),
                    run.getStatus(),
                    elapsedMs(run),
                    run.getTotalTokens(),
                    run.getErrorMessage(),
                    run.getTraceId(),
                    LocalTimeUtils.format(run.getStartedAt()),
                    LocalTimeUtils.format(run.getEndedAt())));
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("total", result.getTotal());
        data.put("page", safePage);
        data.put("pageSize", safeSize);
        data.put("list", rows);
        return data;
    }

    private Map<String, Object> emptyPage(int page, int pageSize) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("total", 0L);
        data.put("page", page);
        data.put("pageSize", pageSize);
        data.put("list", List.of());
        return data;
    }

    /**
     * 当前用户可见的工作流 id。
     *
     * 把 created_by = 0 的也带上：内置工作流对所有人可见（getEntityOrThrow 就是这么放行的），
     * 列表要是把它们挡掉，就会出现"详情能打开、列表里找不到"的分裂。
     */
    private List<Long> ownedWorkflowIds(Long currentUserId) {
        List<WorkflowEntity> workflows = workflowMapper.selectList(
                new LambdaQueryWrapper<WorkflowEntity>()
                        .select(WorkflowEntity::getId)
                        .and(w -> w.eq(WorkflowEntity::getCreatedBy, currentUserId)
                                .or()
                                .eq(WorkflowEntity::getCreatedBy, SYSTEM_OWNER)));
        List<Long> ids = new ArrayList<>(workflows.size());
        for (WorkflowEntity w : workflows) {
            if (w.getId() != null) {
                ids.add(w.getId());
            }
        }
        return ids;
    }

    private String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        String trimmed = status.trim();
        if (!LISTABLE_STATUS.contains(trimmed)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "status 只支持 running / success / failed，收到: " + trimmed);
        }
        return trimmed;
    }

    /**
     * 可选 id 参数解析。
     *
     * 传了但不是数字时直接报参数错误，不当作"没传"：
     * 静默降级成不过滤会把"查某个工作流"变成"查全部"，用户看不出自己筛错了。
     */
    private Long parseOptionalId(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            long value = Long.parseLong(raw.trim());
            if (value <= 0) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, field + " 必须是正整数");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, field + " 不是合法的数字: " + raw);
        }
    }

    private Map<Long, List<WorkflowRunNodeEntity>> loadNodes(List<WorkflowRunEntity> runs) {
        Set<Long> runIds = new LinkedHashSet<>();
        for (WorkflowRunEntity r : runs) {
            if (r.getId() != null) {
                runIds.add(r.getId());
            }
        }
        if (runIds.isEmpty()) {
            return Map.of();
        }
        List<WorkflowRunNodeEntity> nodes = nodeMapper.selectList(
                new LambdaQueryWrapper<WorkflowRunNodeEntity>()
                        .in(WorkflowRunNodeEntity::getRunId, runIds)
                        .orderByAsc(WorkflowRunNodeEntity::getId));
        Map<Long, List<WorkflowRunNodeEntity>> grouped = new LinkedHashMap<>();
        for (WorkflowRunNodeEntity n : nodes) {
            grouped.computeIfAbsent(n.getRunId(), k -> new ArrayList<>()).add(n);
        }
        return grouped;
    }

    private Map<Long, String> loadWorkflowNames(List<WorkflowRunEntity> runs) {
        Set<Long> ids = new LinkedHashSet<>();
        for (WorkflowRunEntity r : runs) {
            if (r.getWorkflowId() != null) {
                ids.add(r.getWorkflowId());
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> names = new HashMap<>(ids.size());
        for (WorkflowEntity w : workflowMapper.selectBatchIds(ids)) {
            names.put(w.getId(), w.getName());
        }
        return names;
    }

    /**
     * 耗时现算：库里只存起止时间。任一端缺失（未结束）返回 null，
     * 前端据此展示"进行中"，而不是把 0 当成 instantaneous。
     */
    private Integer elapsedMs(WorkflowRunEntity run) {
        if (run.getStartedAt() == null || run.getEndedAt() == null) {
            return null;
        }
        long ms = Duration.between(run.getStartedAt(), run.getEndedAt()).toMillis();
        return ms < 0 ? null : (int) ms;
    }
}