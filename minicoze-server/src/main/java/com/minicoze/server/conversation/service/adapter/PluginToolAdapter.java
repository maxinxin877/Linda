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
 * 🔴 <b>parameters 的类型责任在核心 F（10-27 起）</b>：本类曾承担
 * {@code JsonNode → Map} 的转换，因为当时
 * {@code map.put("parameters", tool.getParameters())} 装的是
 * {@code PluginToolEntity.parameters}（{@code JsonNode} + {@code JacksonTypeHandler}），
 * 直接强转必 {@code ClassCastException}——而且**只在真调模型时才炸**，看日志查不出来。
 *
 * 现在核心 F 已新增 {@code toParametersMap(JsonNode)}，在**自己的出口**用
 * {@code convertValue(TypeReference<Map>)} 转好再返回，脏数据（null / NullNode /
 * 非对象）也在那边兜底成空 Map。**责任回到了正确的模块**，本类只需按 Map 取用。
 *
 * 仍然保留一个 {@code JsonNode} 兜底分支：成本只有几行，却能在核心 F 回退、或将来
 * 有人绕过 Service 直接组装 map 时避免整条对话崩掉。**但不会再对 String 做二次解析**
 * ——把一段转义 JSON 文本喂给模型做 schema，解析失败时是静默给错，比报错更难查。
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
     * 核心 F 自 10-27 起在自己的出口用 {@code toParametersMap(JsonNode)} 转好再返回，
     * 所以正常路径**只有 Map 一种形态**。方法保持 {@code Object} 入参，是为了不把
     * 上游实现细节硬编进签名——队友改返回类型时这里不用跟着改。
     *
     * @return 永远不返回 null，拿不到可用 schema 就给空 schema
     */
    private Map<String, Object> toParameters(Object raw) {
        if (raw == null) {
            return EMPTY_PARAMETERS;
        }

        // ✅ 正常路径：核心 F 已转好
        if (raw instanceof Map<?, ?> map) {
            return map.isEmpty() ? EMPTY_PARAMETERS : convert(map);
        }

        // ⚠️ 兜底：核心 F 回退、或将来有人绕过 Service 自己拼 map 时仍可能给 JsonNode。
        //    几行代码换「不炸整条对话」，值得留；但**不再做 String 二次解析**——
        //    parameters 的语义是 JSON 对象，出现字符串说明上游契约已被破坏，
        //    静默解析成 schema 反而掩盖问题。
        if (raw instanceof JsonNode node) {
            if (node.isNull() || node.isMissingNode() || node.isEmpty()) {
                return EMPTY_PARAMETERS;
            }
            if (node.isObject()) {
                log.warn("[plugin-adapter] parameters 仍是 JsonNode，说明核心 F 的"
                        + " toParametersMap 未生效，请检查 getToolsByPluginIds");
                return convert(node);
            }
            log.warn("[plugin-adapter] parameters 不是 JSON 对象，按空 schema 处理 type={}",
                    node.getNodeType());
            return EMPTY_PARAMETERS;
        }

        // 🔴 契约破坏：记 warn 而不是静默兜底，让问题在日志里可见
        log.warn("[plugin-adapter] parameters 类型非预期 {}，按空 schema 处理"
                + "（核心 F 应返回 Map）", raw.getClass().getName());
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