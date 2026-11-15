package com.minicoze.server.workflow.service.engine;

import com.minicoze.server.workflow.dto.CanvasGraphDTO;

public interface NodeExecutor {
    /**
     * 执行节点的逻辑。
     *
     * <p>为什么要把 {@code agentId} 传进来：知识库检索、插件调用在「有 Agent 上下文」时
     * 能吃到绑定行上的检索参数，也能把 agent_id 写进检索 / 调用流水，事后按 Agent 归因。
     * 编辑器里直接运行没有 Agent，此时为 {@code null}，各执行器必须按「无 Agent」分支走，
     * 不能为了省事硬编码一个假 ID —— 那会把越权检索和错误的归因一起写进库里。
     *
     * @param node      当前节点的 JSON 定义（data 中的变量已被引擎替换）
     * @param inputData 上游传进来的数据
     * @param traceId   全链路追踪 ID
     * @param agentId   本次运行所属 Agent；编辑器内直接运行时为 null
     * @return 当前节点执行后的输出数据
     */
    String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId);

    /**
     * 获取当前执行器对应的节点类型 (start, end, llm, etc.)
     */
    String getType();
}
