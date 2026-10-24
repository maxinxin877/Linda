package com.minicoze.server.workflow.service;

import com.minicoze.server.workflow.dto.BindWorkflowRequestDTO;
import com.minicoze.server.workflow.dto.UpdateBindingRequestDTO;
import com.minicoze.server.workflow.vo.BindingVO;

import java.util.List;

/**
 * Agent-工作流绑定服务接口。
 */
public interface AgentWorkflowBindingService {

    /**
     * 绑定工作流
     */
    BindingVO bindWorkflow(BindWorkflowRequestDTO request);

    /**
     * 更新绑定状态（启停）
     */
    void updateBinding(String bindId, UpdateBindingRequestDTO request);

    /**
     * 解绑（软删除）
     */
    void unbind(String bindId);

    /**
     * 查询某个 Agent 绑定的全部工作流列表
     */
    List<BindingVO> listBindingsByAgent(String agentId);

    /**
     * 查询某工作流被哪些 Agent 绑定
     */
    List<BindingVO> listAgentsByWorkflow(String workflowId);
}