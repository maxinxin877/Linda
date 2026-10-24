package com.minicoze.server.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.minicoze.server.conversation.service.AgentVersionProvider;
import com.minicoze.server.conversation.service.ModelConnectionProvider;

/**
 * 本地开发用的模型连接占位实现（核心 A / 核心 D 未接入时的临时通道）。
 *
 * <p>🔴 <b>这是临时通道，队友的实现合并后必须删掉本类</b>：
 * 核心 A 负责 {@code agent_version.model_config_id}，
 * 核心 D 负责 {@code model_config} 的 baseUrl / apiKey / modelName。
 * 这两件事现在都还没有，本类用配置项直接顶替，好让对话链路先跑起来。
 *
 * <p>🔴 <b>必须靠 {@code minicoze.dev.llm.enabled} 开关隔离</b>：
 * {@code AgentConfigServiceImpl} 用的是 {@code ObjectProvider.getIfAvailable()}，
 * 容器里一旦有**两个** {@link ModelConnectionProvider} 实现，
 * 它会抛 {@code NoUniqueBeanDefinitionException}，应用直接起不来。
 * 所以队友的实现进来后，本类靠这个开关自动退场，不会撞车。
 *
 * <p>🔴 <b>API Key 不写死在代码里</b>：从环境变量读。配置项缺失时
 * {@code @ConditionalOnProperty} 直接不装配本类，应用照常启动。
 *
 * <p>放基础层 {@code config/} 而不是模块内：模块内只允许六层 + {@code util/}，
 * 而本类有 Spring Bean 语义（不是无状态工具类），见 docs/08 §1.2。
 */
@Configuration
@ConditionalOnProperty(prefix = "minicoze.dev.llm", name = "enabled", havingValue = "true")
public class DevLlmConfig {

    /**
     * 开发用模型连接。
     *
     * <p>🔴 忽略入参 {@code modelConfigId}：核心 D 的 model_config 表还不存在，
     * 没有真正的 id 可查，直接返回配置项里的连接信息。
     */
    @Bean
    public ModelConnectionProvider devModelConnectionProvider(
            @Value("${minicoze.dev.llm.base-url}") String baseUrl,
            @Value("${minicoze.dev.llm.api-key}") String apiKey,
            @Value("${minicoze.dev.llm.model-name}") String modelName) {
        return modelConfigId -> new ModelConnectionProvider.ModelConnection(
                baseUrl, modelName, apiKey);
    }

    /**
     * 开发用版本信息。
     *
     * <p>🔴 返回固定值：核心 A 的 agent / agent_version 表还不存在，
     * 随便给一个非 null 的 id，让 {@code AgentConfigServiceImpl} 能往下走。
     * 返回 null 会被判成「该 Agent 未关联模型配置」，直接短路成空连接。
     *
     * <p>🔴 用匿名类而不是 lambda：{@code AgentVersionProvider} 有两个方法，
     * 不是函数式接口，lambda 编译不过。
     *
     * @param historyTurns 本地调试用的历史轮数。核心 A 接入后这个值来自
     *                      {@code agent_version.history_turns}，本项失效。
     *                      留空 = 用服务端默认 10 轮。
     */
    @Bean
    public AgentVersionProvider devAgentVersionProvider(
            @Value("${minicoze.dev.llm.model-config-id:1}") Long modelConfigId,
            @Value("${minicoze.dev.llm.history-turns:}") String historyTurns) {
        // 🔴 配置项留空时转成 null（= 字段未配置，走服务端默认 10 轮）。
        //    不用 Integer 直接注入：空串转 Integer 会抛转换异常，
        //    而「没配」和「配了 0」在语义上完全不同（0 = 明确不带历史）。
        final Integer turns = historyTurns == null || historyTurns.isBlank()
                ? null
                : Integer.valueOf(historyTurns.trim());
        return new AgentVersionProvider() {
            @Override
            public Long findModelConfigId(Long agentId, boolean isPreview) {
                return modelConfigId;
            }

            @Override
            public Integer findHistoryTurns(Long agentId, boolean isPreview) {
                // null = 「字段未配置」，由 AgentConfigServiceImpl 走默认值
                return turns;
            }
        };
    }
}
