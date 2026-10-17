package com.minicoze.server.service.engine.impl;

import com.minicoze.server.dto.CanvasGraphDTO;
import com.minicoze.server.service.engine.NodeExecutor;
import org.springframework.stereotype.Component;

@Component
public class StartNodeExecutor implements NodeExecutor {
    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData) {
        return inputData;
    }

    @Override
    public String getType() {
        return "start";
    }
}