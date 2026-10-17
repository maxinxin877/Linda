package com.minicoze.server.service;

import com.minicoze.server.dto.CreatePluginRequestDTO;
import com.minicoze.server.dto.CreatePluginToolRequestDTO;
import com.minicoze.server.dto.TestToolRequestDTO;
import com.minicoze.server.vo.PluginDetailVO;
import com.minicoze.server.vo.PluginVO;

import java.util.List;
import java.util.Map;

public interface PluginService {
    PluginDetailVO createPlugin(CreatePluginRequestDTO request);
    List<PluginVO> listPlugins(String keyword);
    PluginDetailVO getPluginDetail(String pluginId);
    PluginDetailVO addTool(String pluginId, CreatePluginToolRequestDTO request);
    Map<String, Object> testTool(String pluginId, String toolId, TestToolRequestDTO request);
}