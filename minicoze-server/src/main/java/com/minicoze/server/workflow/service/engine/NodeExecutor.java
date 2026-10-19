package com.minicoze.server.workflow.service.engine;

import com.minicoze.server.workflow.dto.CanvasGraphDTO;

public interface NodeExecutor {
    /**
     * 执行节点的逻辑
     * @param node 当前节点的 JSON 定义
     * @param inputData 上游传进来的数据
     * @return 当前节点执行后的输出数据
     */
    String execute(CanvasGraphDTO.Node node, String inputData, String traceId);

    /**
     * 获取当前执行器对应的节点类型 (start, end, llm, etc.)
     */
    String getType();
}