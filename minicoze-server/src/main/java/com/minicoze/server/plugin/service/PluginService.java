package com.minicoze.server.plugin.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.plugin.dto.CreatePluginRequestDTO;
import com.minicoze.server.plugin.dto.CreatePluginToolRequestDTO;
import com.minicoze.server.plugin.dto.TestToolRequestDTO;
import com.minicoze.server.plugin.vo.PluginDetailVO;
import com.minicoze.server.plugin.vo.PluginVO;
import com.minicoze.server.plugin.vo.ToolInvokeVO; // 🌟 引入新建的 VO

import java.util.List;
import java.util.Map;

public interface PluginService {
    PluginDetailVO createPlugin(CreatePluginRequestDTO request);
    List<PluginVO> listPlugins(String keyword);
    PluginDetailVO getPluginDetail(String pluginId);
    PluginDetailVO addTool(String pluginId, CreatePluginToolRequestDTO request);

    // 前端测试接口
    Map<String, Object> testTool(String pluginId, String toolId, TestToolRequestDTO request);

    // 🌟 核心修改：正式调用工具，返回值改为 ToolInvokeVO
    ToolInvokeVO invokeTool(String toolName, JsonNode args, String traceId, String toolCallId, String agentId);
}