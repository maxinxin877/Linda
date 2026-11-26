package com.minicoze.server.workflow.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.entity.WorkflowEntity;
import com.minicoze.server.workflow.entity.WorkflowRunEntity;
import com.minicoze.server.workflow.mapper.WorkflowMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunMapper;
import com.minicoze.server.workflow.service.WorkflowRunControlService;
import com.minicoze.server.workflow.service.engine.WorkflowRunCancellationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 中止运行：校验归属与状态后，把请求登记到内存表，由引擎在节点之间兑现。
 *
 * 为什么不在这里直接把 workflow_run 改成 failed：
 * 引擎随后还会写节点行、写终态的 durationMs / usage，接口线程抢先改状态
 * 会让运行记录出现「状态 failed 但有节点还在 running」的自相矛盾快照。
 * 因此状态只能由真正在跑的那个线程收尾。
 */
@Service
public class WorkflowRunControlServiceImpl implements WorkflowRunControlService {

    private static final Logger log = LoggerFactory.getLogger(WorkflowRunControlServiceImpl.class);

    private static final String STATUS_RUNNING = "running";
    private static final String STATUS_CANCELLING = "cancelling";

    /** 系统内置工作流的 created_by，与 getEntityOrThrow 的放行口径保持一致 */
    private static final long SYSTEM_OWNER = 0L;

    private final WorkflowRunMapper runMapper;
    private final WorkflowMapper workflowMapper;
    private final WorkflowRunCancellationRegistry cancellationRegistry;

    public WorkflowRunControlServiceImpl(WorkflowRunMapper runMapper,
            WorkflowMapper workflowMapper,
            WorkflowRunCancellationRegistry cancellationRegistry) {
        this.runMapper = runMapper;
        this.workflowMapper = workflowMapper;
        this.cancellationRegistry = cancellationRegistry;
    }

    @Override
    public Map<String, Object> cancelRun(Long currentUserId, String runId) {
        if (currentUserId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        Long id = parseRunId(runId);

        WorkflowRunEntity run = runMapper.selectById(id);
        if (run == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "运行记录不存在: " + runId);
        }
        assertOwned(currentUserId, run);

        if (!STATUS_RUNNING.equals(run.getStatus())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "该运行已结束（status=" + run.getStatus() + "），不能中止");
        }

        cancellationRegistry.request(id);
        log.info("工作流中止已受理 runId={} workflowId={} userId={}", id, run.getWorkflowId(), currentUserId);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("runId", String.valueOf(id));
        data.put("status", STATUS_CANCELLING);
        data.put("message", "已提交中止请求，引擎会在当前节点执行结束后中断");
        return data;
    }

    /**
     * 归属校验：运行记录本身没有 user_id 列，只能反查工作流的 created_by。
     *
     * 用 404 而不是 403：与详情接口口径一致，不让人试探「这个 runId 存不存在」。
     */
    private void assertOwned(Long currentUserId, WorkflowRunEntity run) {
        WorkflowEntity workflow = run.getWorkflowId() == null
                ? null
                : workflowMapper.selectById(run.getWorkflowId());
        if (workflow == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "运行记录不存在: " + run.getId());
        }
        Long owner = workflow.getCreatedBy();
        boolean owned = owner != null && (owner.equals(currentUserId) || owner == SYSTEM_OWNER);
        if (!owned) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "运行记录不存在: " + run.getId());
        }
    }

    private Long parseRunId(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "运行 ID 不能为空");
        }
        try {
            long parsed = Long.parseLong(raw.trim());
            if (parsed <= 0) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "运行 ID 不是合法的数字: " + raw);
            }
            return parsed;
        } catch (NumberFormatException e) {
            // 不能静默当成 null 去查全表：一个写错的中止请求必须明确失败
            throw new BusinessException(ErrorCode.PARAM_INVALID, "运行 ID 不是合法的数字: " + raw);
        }
    }
}
