package com.minicoze.server.workflow.service.engine.impl;

import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.service.engine.NodeExecutor;
import org.springframework.stereotype.Component;

@Component // 千万别漏了这个注解，这是让工厂能找到它的关键
public class EndNodeExecutor implements NodeExecutor {

    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId) {
        // 结束节点什么都不用干，直接把上游的数据透传出去
        return inputData;
    }

    @Override
    public String getType() {
        return "end"; // 必须返回 "end"
    }
}