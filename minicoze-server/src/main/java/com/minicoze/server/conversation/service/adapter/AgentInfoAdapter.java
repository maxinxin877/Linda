package com.minicoze.server.conversation.service.adapter;

import org.springframework.stereotype.Component;

import com.minicoze.server.agent.service.AgentService;
import com.minicoze.server.agent.vo.AgentRuntimeConfigVO;
import com.minicoze.server.common.model.agent.AgentInfo;
import com.minicoze.server.conversation.service.AgentInfoProvider;

/**
 * {@link AgentInfoProvider} 实现：把核心 A 的
 * {@code AgentService#getRuntimeConfig} 返回值映射成本模块的 {@link AgentInfo}。
 *
 * 本类补的是一个真实断点：合并核心 A 后对话链路一直拿不到真实 Agent 配置，
 * {@code AgentInfoProvider} 全仓没有实现，唯一提供方挂在
 * {@code minicoze.dev.llm.enabled=true} 这个必须保持 false 的开关下，
 * 于是 {@code AgentConfigServiceImpl#build} 恒走 {@code info == null} 分支，
 * 系统提示词、模型、历史轮数、三路绑定全部下发不了。走的是同一条空分支，测试跑绿也发现不了。
 *
 * 只做类型转换，不加业务判断：
 * - id 类字段 A 侧以 String 出参（浏览器口径），本模块契约为 Long，这里转
 * - BigDecimal 转 Double：temperature/topP 都是 0~2 的小数，精度足够
 * - 40400 / 40903 由核心 A 在 {@code getRuntimeConfig} 内部抛，本类不重复判，
 *   也不吞异常改成返回 null：「Agent 还没发布」必须让调用方看到，不能带空配置继续跑
 *
 * 不做归属校验：{@code getRuntimeConfig} 刻意不收 userId，A 侧只按 id 查。
 * 外部 SDK 链路的越权校验由核心 E 拿 {@code AgentInfo#createdBy} 与 X-User-Id 比对。
 *
 * 全项目里只有 {@code adapter/} 下的类允许 import 队友模块。核心 A 改方法名或
 * 返回类型只影响本文件，{@code AgentConfigServiceImpl} 一行不用动。
 */
@Component
public class AgentInfoAdapter implements AgentInfoProvider {

    private final AgentService agentService;

    public AgentInfoAdapter(AgentService agentService) {
        this.agentService = agentService;
    }

    @Override
    public AgentInfo find(Long agentId, boolean isPreview) {
        return map(agentService.getRuntimeConfig(agentId, isPreview));
    }

    @Override
    public AgentInfo find(Long agentId, boolean isPreview, Long publishedVersionId) {
        if (publishedVersionId == null) return find(agentId, isPreview);
        return map(agentService.getRuntimeConfig(agentId, isPreview, publishedVersionId));
    }

    private AgentInfo map(AgentRuntimeConfigVO config) {
        if (config == null) {
            return null;
        }
        return new AgentInfo(
                parseId(config.versionId()),
                config.systemPrompt(),
                parseId(config.modelConfigId()),
                config.modelProvider(),
                config.modelName(),
                toDouble(config.temperature()),
                toDouble(config.topP()),
                config.maxTokens(),
                // null = 未配置（走核心 E 默认 10 轮）；0 = 明确不带历史。
                // 两条语义不同，绝不能把 null 兜成 0
                config.historyTurns(),
                config.workflows(),
                config.kbs(),
                config.plugins(),
                config.toolCallLimit(),
                config.bindingSnapshots().stream().map(binding -> {
                    java.util.Map<String, Object> value = new java.util.LinkedHashMap<>();
                    value.put("resourceType", binding.resourceType());
                    value.put("resourceId", binding.resourceId());
                    value.put("resourceVersion", binding.resourceVersion());
                    value.put("enabled", binding.enabled());
                    value.put("sortOrder", binding.sortOrder());
                    value.put("topK", binding.topK());
                    value.put("scoreThreshold", binding.scoreThreshold());
                    value.put("configJson", binding.configJson());
                    return value;
                }).toList(),
                // 视觉模型配置：直接透传字符串 id，由 AgentInfo 内部按需解析。
                // 不在适配器里 parseLong：解析失败时要能降级成「未配置」，
                // 让视觉能力单独失效，而不是让整轮对话起不来。
                config.visionConfigId(),
                // createdBy 是 agent 表的列，外部 SDK 链路靠它做越权校验。
                // 它在 VO 里排第 2 位而不是末尾，用的是访问器按名取值，
                // 所以 A 侧以后改字段顺序也不会串位。
                resolveCreatedBy(config));
    }

    /**
     * 取 Agent 归属用户（{@code agent.created_by}）。
     *
     * 这条链路是 SDK 越权校验的唯一起点：
     * agent.created_by → 本方法 → AgentInfo#createdBy
     * → ApiChatServiceImpl#checkOwnership 与 api_key 反查出的 userId 比对，不一致返 40300。
     *
     * 本方法曾恒返 null，导致 checkOwnership 恒走放行分支，拿到任一 api_key
     * 就能跑别人的 Agent。核心 A 已在 AgentRuntimeConfigVO 里补上 createdBy，此处改为真实读取。
     *
     * 仍接受 null：{@code created_by} 列本身可空，此时调用方按约定跳过校验而非全盘拒绝，
     * 上游少一个字段不该放大成所有请求不可用。
     */
    private Long resolveCreatedBy(AgentRuntimeConfigVO config) {
        return parseId(config.createdBy());
    }

    /** String → Long；null / 空串 / 非法值一律 null（契约上都是「未配置」） */
    private static Long parseId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException ex) {
            // 不静默当成 0：0 会变成「指向一个不存在的配置」
            return null;
        }
    }

    private static Double toDouble(java.math.BigDecimal value) {
        return value == null ? null : value.doubleValue();
    }
}
