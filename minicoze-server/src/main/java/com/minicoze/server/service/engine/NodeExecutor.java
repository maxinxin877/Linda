package com.minicoze.server.service.engine;

import com.minicoze.server.dto.CanvasGraphDTO;

public interface NodeExecutor {
    String execute(CanvasGraphDTO.Node node, String inputData);
    String getType();
}