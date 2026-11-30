package com.minicoze.server.plugin.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.plugin.dto.CreatePluginRequestDTO;
import com.minicoze.server.plugin.dto.CreatePluginToolRequestDTO;
import com.minicoze.server.plugin.dto.TestToolRequestDTO;
import com.minicoze.server.plugin.dto.UpdatePluginRequestDTO;
import com.minicoze.server.plugin.dto.UpdatePluginToolRequestDTO;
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

    /**
     * 修改插件基础信息（名称 / 描述 / 图标）。
     *
     * code 不在可改范围内：它是工具全名的前缀，改了会让所有已绑定的 Agent
     * 拼出一个执行侧不存在的工具名。
     */
    PluginDetailVO updatePlugin(String pluginId, UpdatePluginRequestDTO request);

    /** 启用 / 停用插件。停用后不出现在列表里，也不能再被调用 */
    PluginDetailVO updatePluginStatus(String pluginId, String status);

    // ==================== 工具管理 ====================

    /**
     * 修改工具。
     *
     * 可改 name / description / parameters / outputSchema / httpConfig；
     * code 与 type 不可改，理由见 DTO 注释。
     */
    PluginDetailVO updateTool(String pluginId, String toolId, UpdatePluginToolRequestDTO request);

    /** 启用 / 停用工具。停用后模型看不到它，解析也查不到 */
    PluginDetailVO updateToolStatus(String pluginId, String toolId, String status);

    /**
     * 软删除工具。
     *
     * 内置工具不可删：它们是平台已承诺的能力，删掉等于砍功能。
     * 自建工具删除后，引用它的评测数据集与工作流节点会在下次执行时报
     * 「未知工具」，属于用户自己删的后果，不在这里拦截。
     */
    void deleteTool(String pluginId, String toolId);

    // ==================== 工具执行 ====================
    Map<String, Object> testTool(String pluginId, String toolId, TestToolRequestDTO request);

    ToolInvokeVO invokeTool(String pluginId, String toolCode, JsonNode args,
                            String traceId, String toolCallId, String agentId);

    /**
     * 带调用来源的执行入口。
     *
     * <p>为什么不让实现内部自己推断：同一个方法被 Agent 对话、工作流节点、评测批次、
     * 插件测试按钮四个入口调用，靠 agentId 是否为空、toolCallId 前缀来猜，
     * 一旦有人改了前缀规则，历史统计口径就悄悄变了。入口自己声明来源最可靠。
     *
     * <p>做成 default 是为了不打断已有实现与测试里的匿名实现：
     * 不传来源时退回老行为（来源记为 unknown）。
     *
     * @param callerSource agent / workflow / eval / manual / api，未知传 null
     */
    default ToolInvokeVO invokeTool(String pluginId, String toolCode, JsonNode args,
                                    String traceId, String toolCallId, String agentId,
                                    String callerSource) {
        return invokeTool(pluginId, toolCode, args, traceId, toolCallId, agentId);
    }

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
