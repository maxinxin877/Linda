package com.minicoze.server.plugin.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.plugin.dto.CreatePluginRequestDTO;
import com.minicoze.server.plugin.dto.CreatePluginToolRequestDTO;
import com.minicoze.server.plugin.dto.TestToolRequestDTO;
import com.minicoze.server.plugin.vo.PluginDetailVO;
import com.minicoze.server.plugin.vo.PluginVO;

import java.util.List;
import java.util.Map;

public interface PluginService {
    PluginDetailVO createPlugin(CreatePluginRequestDTO request);
    List<PluginVO> listPlugins(String keyword);
    PluginDetailVO getPluginDetail(String pluginId);
    PluginDetailVO addTool(String pluginId, CreatePluginToolRequestDTO request);
    Map<String, Object> testTool(String pluginId, String toolId, TestToolRequestDTO request);

    // 新增：正式调用工具
    Map<String, Object> invokeTool(String toolName, JsonNode args, String traceId, String toolCallId, String agentId);
}