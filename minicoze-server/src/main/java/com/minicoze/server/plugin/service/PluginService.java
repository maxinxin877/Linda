package com.minicoze.server.plugin.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.plugin.dto.CreatePluginRequestDTO;
import com.minicoze.server.plugin.dto.CreatePluginToolRequestDTO;
import com.minicoze.server.plugin.dto.TestToolRequestDTO;
import com.minicoze.server.plugin.vo.PluginDetailVO;
import com.minicoze.server.plugin.vo.PluginVO;
import com.minicoze.server.plugin.vo.ToolInvokeVO;

import java.util.List;
import java.util.Map;

public interface PluginService {

    // ==================== 插件管理 ====================
    /** 新建插件 */
    PluginDetailVO createPlugin(CreatePluginRequestDTO request);

    /** 插件列表（keyword 模糊匹配 name） */
    List<PluginVO> listPlugins(String keyword);

    /** 插件详情（含工具列表） */
    PluginDetailVO getPluginDetail(String pluginId);

    /** 在插件下新建工具 */
    PluginDetailVO addTool(String pluginId, CreatePluginToolRequestDTO request);

    /**
     * 软删除插件，并连带软删它名下的工具。
     *
     * 三条拦截：内置插件由平台维护不可删；仍被 Agent 绑定时要求先解绑；
     * 已删除或不存在的插件一律按「不存在」处理。
     */
    void deletePlugin(String pluginId);

    // ==================== 工具执行 ====================
    Map<String, Object> testTool(String pluginId, String toolId, TestToolRequestDTO request);

    ToolInvokeVO invokeTool(String pluginId, String toolCode, JsonNode args,
                            String traceId, String toolCallId, String agentId);

    // ==================== 工具code 解析 ====================
    Long getPluginIdByCode(String pluginCode);

    String getToolCodeByPluginAndCode(Long pluginId, String toolCode, String fullToolCode);

    Long getPluginIdByToolCode(String toolCode);


    // ==================== 【给核心E（Agent调度）内部调用】 ====================
    /**
     * 根据插件ID集合(Long)批量查询可用工具元信息，给模型function calling使用
     * @param pluginIds 插件id集合
     * @return 工具元信息列表
     */
    List<Map<String, Object>> getToolsByPluginIds(List<Long> pluginIds);

}
