package com.minicoze.server.conversation.service.adapter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.model.agent.PluginToolMeta;
import com.minicoze.server.conversation.service.PluginToolPort;
import com.minicoze.server.plugin.service.PluginService;

/**
 * {@link PluginToolPort} 实现：把核心 F 的 {@code PluginService.getToolsByPluginIds}
 * 返回值映射成本模块的 {@link PluginToolMeta}。
 *
 * 🔴 全项目里只有 adapter/ 下的类允许 import 队友模块。核心 F 改方法名、改返回类型、
 * 改字段命名，都只影响本文件，装配侧（AgentConfigServiceImpl）一行不用动。
 *
 * 🔴 parameters 必须做 JsonNode → Map 转换，这是本类存在的最大理由：
 * {@code PluginServiceImpl.getToolsByPluginIds} 内部写的是
 * {@code map.put("parameters", tool.getParameters())}，而
 * {@code PluginToolEntity.parameters} 的类型是 {@code JsonNode}
 * （{@code @TableField(typeHandler = JacksonTypeHandler.class)}）。
 * 所以拿到的 map 里 parameters 实际是 JsonNode 而非 Map，直接强转会
 * ClassCastException。这里统一转成 Map 再往外给。
 */
@Component
public class PluginToolAdapter implements PluginToolPort {

    private static final Logger log = LoggerFactory.getLogger(PluginToolAdapter.class);

    /**
     * 空入参 schema。给 {@code {"type":"object","properties":{}}} 而非 null：
     * null 会让模型收到的函数定义不合法，部分厂商直接 400。
     */
    private static final Map<String, Object> EMPTY_PARAMETERS =
            Map.of("type", "object", "properties", Map.of());

    private final PluginService pluginService;

    /**
     * 用容器里的 ObjectMapper，不自己 new：
     * 要与全局 Jackson 配置保持同一套 Feature 开关，否则 JsonNode 解析行为可能不一致。
     */
    private final ObjectMapper objectMapper;

    public PluginToolAdapter(PluginService pluginService, ObjectMapper objectMapper) {
        this.pluginService = pluginService;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<PluginToolMeta> listAvailableTools(List<Long> pluginIds) {
        // 🔴 空必须直接返回，不能退化成查全量——否则没绑插件的 Agent 会拿到全公司工具
        if (pluginIds == null || pluginIds.isEmpty()) {
            return List.of();
        }

        List<Map<String, Object>> rawList = pluginService.getToolsByPluginIds(pluginIds);
        if (rawList == null || rawList.isEmpty()) {
            return List.of();
        }

        List<PluginToolMeta> result = new ArrayList<>(rawList.size());
        for (Map<String, Object> raw : rawList) {
            PluginToolMeta meta = toMeta(raw);
            if (meta != null) {
                result.add(meta);
            }
        }

        log.info("[plugin-adapter] 插件工具元数据 pluginIds={} 查到={} 可用={}",
                pluginIds.size(), rawList.size(), result.size());
        return result;
    }

    /**
     * 单条 map → {@link PluginToolMeta}。
     *
     * 字段名与核心 F 的实现逐字对应（pluginId / pluginCode / toolId / toolCode /
     * description / parameters），对方多给的 pluginName / toolName 忽略。
     *
     * @return 拼不出工具名或定位不到插件的返回 null（由调用方跳过）
     */
    private PluginToolMeta toMeta(Map<String, Object> raw) {
        Long pluginId = toLong(raw.get("pluginId"));
        Long toolId = toLong(raw.get("toolId"));
        String pluginCode = toStr(raw.get("pluginCode"));
        String toolCode = toStr(raw.get("toolCode"));

        // 缺任何一个都调不通：拼不出 {pluginCode}__{toolCode} 或拿不到 refId=pluginId
        if (pluginId == null || pluginCode == null || toolCode == null) {
            log.warn("[plugin-adapter] 插件工具缺 pluginId/pluginCode/toolCode，跳过"
                    + " pluginId={} toolId={} pluginCode={} toolCode={}",
                    pluginId, toolId, pluginCode, toolCode);
            return null;
        }

        String description = toStr(raw.get("description"));
        return new PluginToolMeta(
                pluginId,
                pluginCode,
                toolId,
                toolCode,
                description == null ? "" : description,
                toParameters(raw.get("parameters")));
    }

    /**
     * 把核心 F 给的 parameters 规整成 {@code Map<String,Object>}。
     *
     * 三种输入都要吃得下：JsonNode（当前实际形态）、Map（对方将来改成直接给 Map）、
     * 字符串（更早期实体映射成 String 的形态）。字符串那支走 ObjectMapper 二次解析，
     * 因为它就是转义过的 JSON 文本——直接把字符串塞给模型，schema 解析必失败。
     *
     * @return 永远不返回 null，解析不出来给空 schema
     */
    private Map<String, Object> toParameters(Object raw) {
        if (raw == null) {
            return EMPTY_PARAMETERS;
        }

        if (raw instanceof Map<?, ?> map) {
            if (map.isEmpty()) {
                return EMPTY_PARAMETERS;
            }
            return convert(map);
        }

        if (raw instanceof JsonNode node) {
            // NullNode / 空对象都当没给
            if (node.isNull() || node.isMissingNode() || node.isEmpty()) {
                return EMPTY_PARAMETERS;
            }
            if (node.isObject()) {
                return convert(node);
            }
            // 理论上不该出现：parameters 是对象。但脏数据不该炸掉整个对话
            log.warn("[plugin-adapter] parameters 不是 JSON 对象，按空 schema 处理 type={}",
                    node.getNodeType());
            return EMPTY_PARAMETERS;
        }

        if (raw instanceof String text) {
            if (text.isBlank()) {
                return EMPTY_PARAMETERS;
            }
            try {
                JsonNode parsed = objectMapper.readTree(text);
                if (parsed != null && parsed.isObject() && !parsed.isEmpty()) {
                    return convert(parsed);
                }
            } catch (Exception ex) {
                log.warn("[plugin-adapter] parameters 字符串解析失败，按空 schema 处理", ex);
            }
            return EMPTY_PARAMETERS;
        }

        log.warn("[plugin-adapter] parameters 类型不认识 {}，按空 schema 处理",
                raw.getClass().getName());
        return EMPTY_PARAMETERS;
    }

    private Map<String, Object> convert(Object source) {
        try {
            Map<String, Object> map = objectMapper.convertValue(
                    source, new TypeReference<Map<String, Object>>() {});
            return map == null || map.isEmpty() ? EMPTY_PARAMETERS : map;
        } catch (Exception ex) {
            log.warn("[plugin-adapter] parameters 转 Map 失败，按空 schema 处理", ex);
            return EMPTY_PARAMETERS;
        }
    }

    /**
     * 取 Long。核心 F 直接放 Long（注释说「全局 JsonSerialize 注解会自动转 String」，
     * 但那是序列化阶段的事，进程内拿到的仍是 Long）。这里同时兼容字符串形态，
     * 免得对方哪天改成给字符串就断。
     */
    private static Long toLong(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Long l) {
            return l;
        }
        if (v instanceof Number n) {
            return n.longValue();
        }
        String s = v.toString().trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(s);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String toStr(Object v) {
        if (v == null) {
            return null;
        }
        String s = v.toString().trim();
        return s.isEmpty() ? null : s;
    }
}