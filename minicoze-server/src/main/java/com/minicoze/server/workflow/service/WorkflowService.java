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
    List<Map<String, Object>> getWorkflowsByIds(List<Long> workflowIds);

    List<Map<String, Object>> getAllActiveWorkflows();
}