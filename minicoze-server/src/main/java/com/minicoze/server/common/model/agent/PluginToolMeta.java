package com.minicoze.server.common.exception.agent;

import java.util.Map;

/**
 * 插件工具元数据（核心 F 生产，核心 E 消费）。
 *
 * @param pluginId    plugin.id，落 plugin_invocation.plugin_id
 * @param pluginCode  plugin.code。拼工具名 {pluginCode}__{toolCode} 用，
 *                    只有 pluginId 拼不出来
 * @param toolId      plugin_tool.id
 * @param toolCode    plugin_tool.code。invoke 接口按它查表，不是按工具全名
 * @param description plugin_tool.description
 * @param parameters  入参 JSON Schema。必须是 JSON 对象而不是字符串——
 *                    plugin_tool.parameters 是 json 列，实体映射成 String
 *                    会返回转义串，模型拿到的 schema 解析不了
 */
public record PluginToolMeta(
        Long pluginId,
        String pluginCode,
        Long toolId,
        String toolCode,
        String description,
        Map<String, Object> parameters) {
}