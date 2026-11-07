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
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.constant.JsonNodeUtils;
import com.minicoze.server.common.constant.LocalTimeUtils;
import com.minicoze.server.workflow.entity.WorkflowEntity;
import com.minicoze.server.workflow.entity.WorkflowRunEntity;
import com.minicoze.server.workflow.entity.WorkflowRunNodeEntity;
import com.minicoze.server.workflow.mapper.WorkflowMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunNodeMapper;
import com.minicoze.server.workflow.service.WorkflowRunQueryService;
import com.minicoze.server.workflow.vo.WorkflowRunNodeVO;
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