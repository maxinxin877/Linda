package com.minicoze.server.workflow.service.engine.impl;

import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.service.engine.NodeExecutor;
import org.springframework.stereotype.Component;

@Component
public class StartNodeExecutor implements NodeExecutor {
    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId) {
        // 开始节点直接透传入参
        return inputData;
    }

    @Override
    public String getType() {
        return "start";
    }
}