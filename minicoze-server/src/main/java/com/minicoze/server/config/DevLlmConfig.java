package com.minicoze.server.config;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.minicoze.server.common.model.agent.AgentInfo;
import com.minicoze.server.conversation.service.AgentInfoProvider;
import com.minicoze.server.conversation.service.ModelConnectionProvider;

/**
 * 本地开发用的模型连接占位实现（核心 A / 基础 D 未接入时的临时通道）。
 *
 * 这是临时通道：核心 A 负责 {@code agent_version.model_config_id} 与绑定表，
 * 基础 D 负责 {@code model_config} 的 baseUrl / apiKey / modelName。
 * 本类用配置项直接顶替，好让对话链路在两者接入前先跑起来。
 *
 * 📌 2026-10-28 起两个 Bean 都可能"自动退场"（原来只靠开关，太脆）：
 * - {@link #devModelConnectionProvider} 加了 {@code @ConditionalOnMissingBean}：
 *       基础 D 的 {@code ModelConnectionAdapter} 一旦存在，本 Bean 自动不装配，
 *       哪怕有人误把 {@code minicoze.dev.llm.enabled} 开成 true 也不会撞车；
 * - {@link #devAgentInfoProvider} 同样加 {@code @ConditionalOnMissingBean}：
 *       核心 A 的 {@code AgentInfoProvider} 实现一旦合入，本 Bean 自动退场。
 *
 * 为什么必须这么做：{@code AgentConfigServiceImpl} 用的是
 * {@code ObjectProvider.getIfAvailable()}，容器里一旦有两个
 * {@link ModelConnectionProvider} 或两个 {@link AgentInfoProvider} 实现，
 * 它会抛 {@code NoUniqueBeanDefinitionException}，应用直接起不来。
 * 靠注释提醒"记得关开关"已经不够可靠了——实测基础 D 合并当晚就差点踩到，
 * 改用条件装配从根上消除这个隐患。
 *
 * API Key 不写死在代码里：从环境变量读。配置项缺失时
 * {@code @ConditionalOnProperty} 直接不装配本类，应用照常启动。
 *
 * 放基础层 {@code config/} 而不是模块内：模块内只允许六层 + {@code util/}，
 * 而本类有 Spring Bean 语义（不是无状态工具类），见 docs/08 §1.2。
 */
@Configuration
@ConditionalOnProperty(prefix = "minicoze.dev.llm", name = "enabled", havingValue = "true")
public class DevLlmConfig {

    private static final Logger log = LoggerFactory.getLogger(DevLlmConfig.class);

    /**
     * 开发用模型连接。
     *
     * 忽略入参 {@code modelConfigId}：本方法是假实现，直接返回配置项里的连接信息。
     *
     * {@code @ConditionalOnMissingBean} 是关键：基础 D 的
     * {@code ModelConnectionAdapter} 存在时本 Bean 自动不装配，避免两个
     * {@link ModelConnectionProvider} 撞车导致应用起不来。
     */
    @Bean
    @ConditionalOnMissingBean(ModelConnectionProvider.class)
    public ModelConnectionProvider devModelConnectionProvider(
            @Value("${minicoze.dev.llm.base-url}") String baseUrl,
            @Value("${minicoze.dev.llm.api-key}") String apiKey,
            @Value("${minicoze.dev.llm.model-name}") String modelName) {
        return modelConfigId -> new ModelConnectionProvider.ModelConnection(
                // 本地开发通道固定按 OpenAI 兼容协议：dev 配置项只有 base-url / api-key /
                // model-name 三项，没有协议维度。真要连 anthropic 服务商，应当走
                // 模型管理配一条真实记录，而不是扩充这个临时通道。
                baseUrl, modelName, apiKey, "openai");
    }

    /**
     * 开发用 Agent 配置。
     *
     * 用 lambda 而不是匿名类：{@link AgentInfoProvider} 只有一个方法，
     * 是函数式接口（原 {@code AgentVersionProvider} 有两个方法，必须写匿名类）。
     *
     * 三个绑定列表都返回空：本地没有绑定表，返回空就走「无工具」分支，
     * 与真实环境「Agent 没绑任何工具」的表现一致，不会掩盖问题。
     *
     * @param modelConfigId 与上面 ModelConnectionProvider 忽略的是同一个值，
     *                      两边只要都非 null 就能走通链路
     * @param modelName     实际调用模型标识，落 agent_trace.model_name
     * @param historyTurns  本地调试用的历史轮数。核心 A 接入后来自
     *                      {@code agent_version.history_turns}，本项失效。
     *                      留空 = 用服务端默认 10 轮
     */
    @Bean
    @ConditionalOnMissingBean(AgentInfoProvider.class)
    public AgentInfoProvider devAgentInfoProvider(
            @Value("${minicoze.dev.llm.model-config-id:1}") Long modelConfigId,
            @Value("${minicoze.dev.llm.model-name:}") String modelName,
            @Value("${minicoze.dev.llm.history-turns:}") String historyTurns) {
        // 🔴 配置项留空时转成 null（= 字段未配置，走服务端默认 10 轮）。
        //    不用 Integer 直接注入：空串转 Integer 会抛转换异常，
        //    而「没配」和「配了 0」在语义上完全不同（0 = 明确不带历史）。
        //
        // 🔴 解析失败也不能让应用起不来：本类是本地调试通道，
        //    为了一个可选配置把整个上下文拖垮不值得。写错就降级成 null
        //    （= 未配置 → 默认 10 轮），并明确告警告知实际生效值。
        Integer parsed = null;
        String raw = historyTurns == null ? "" : historyTurns.trim();
        if (!raw.isEmpty()) {
            try {
                parsed = Integer.valueOf(raw);
            } catch (NumberFormatException e) {
                log.warn("[dev-llm] minicoze.dev.llm.history-turns 不是整数，忽略并按默认值处理 raw={}", raw);
            }
        }
        // 🔴 必须再赋给一个 final 局部变量：lambda 只能捕获 effectively final 变量，
        //    而 parsed 在 try 里被重新赋值，编译期不认它是 final。
        final Integer turns = parsed;
        return (agentId, isPreview) -> new AgentInfo(
                null,                       // versionId：本地没有 agent_version 表
                "",                         // systemPrompt
                modelConfigId,
                null,                       // modelProvider：仅展示用
                modelName,
                0.7,                        // temperature
                null,                       // topP：留空 = 不传，用上游默认
                8192,                       // maxTokens
                turns,                      // historyTurns
                List.of(), List.of(), List.of(),   // workflows / kbs / plugins
                null);                      // createdBy：本地调试无 Agent 表，故留空；真实环境由核心 A 从 agent.created_by 填
    }
}