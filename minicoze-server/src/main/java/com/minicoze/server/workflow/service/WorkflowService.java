package com.minicoze.server.workflow.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.workflow.dto.CreateWorkflowRequestDTO;
import com.minicoze.server.workflow.dto.UpdateWorkflowRequestDTO;
import com.minicoze.server.workflow.vo.WorkflowDetailVO;
import com.minicoze.server.workflow.vo.WorkflowVO;

import java.util.List;
import java.util.Map;

/**
 * 工作流核心服务接口。
 */
public interface WorkflowService {

    /**
     * 创建工作流
     */
    WorkflowDetailVO createWorkflow(CreateWorkflowRequestDTO request);

    /**
     * 获取工作流列表
     */
    List<WorkflowVO> listWorkflows();

    /**
     * 获取工作流详情
     */
    WorkflowDetailVO getWorkflowDetail(String workflowId);

    /**
     * 更新工作流
     */
    WorkflowDetailVO updateWorkflow(String workflowId, UpdateWorkflowRequestDTO request);

    /**
     * 删除工作流（软删除）
     */
    void deleteWorkflow(String workflowId);
    /**
     * 运行工作流
     * @param workflowId 工作流 ID
     * @param inputParams 入参 JSON
     * @param traceId 链路 ID
     * @param toolCallId 工具调用 ID
     * @return 运行结果
     */
    Map<String, Object> runWorkflow(String workflowId, JsonNode inputParams, String traceId, String toolCallId, String agentId);

    /**
     * 异步运行工作流：立即返回 runId，执行交给工作流专用线程池。
     * 前端拿到 runId 后轮询 {@link #getRunDetail(String)} 获取节点级进度。
     *
     * <p>刻意声明成 default：核心 E 那边的测试桩（AdapterTest / AdapterWiringTest）
     * 以匿名类实现了本接口，新增抽象方法会直接打断别人的编译。给个会抛错的默认实现，
     * 既保证本模块之外无需同步改动，又不会在真被调用时静默给出错误结果。
     */
    default Map<String, Object> startWorkflowRunAsync(String workflowId, JsonNode inputParams,
            String traceId, String toolCallId, String agentId) {
        throw new UnsupportedOperationException("startWorkflowRunAsync 仅由 WorkflowServiceImpl 实现");
    }

    /**
     * 按 runId 查运行快照（状态 / 总耗时 / token 汇总 / 节点明细），供前端轮询。
     * default 的原因同 {@link #startWorkflowRunAsync}。
     */
    default Map<String, Object> getRunDetail(String runId) {
        throw new UnsupportedOperationException("getRunDetail 仅由 WorkflowServiceImpl 实现");
    }

    List<Map<String, Object>> getWorkflowsByIds(List<Long> workflowIds);
}