package com.minicoze.server.common.model.agent;

import java.util.List;

/**
 * 核心 A 到核心 E 的 Agent 配置快照。
 *
 * 这是跨模块数据契约：核心 A 生产，核心 E 消费。核心 E 拿到它之后
 * 不再查任何 Agent / 版本 / 绑定表。
 *
 * 绑定关系（workflows / kbs / plugins）只给 id 列表，元数据（name /
 * description / parameters）由核心 E 二次查询 C/F/B 补齐——元数据归属
 * 各自模块，核心 A 不越界持有。
 *
 * agentId 刻意不放进来：核心 E 的请求参数里本来就有，A 侧按它查，
 * 没必要回传。
 *
 * @param versionId     agent_version.id，落 message.agent_version_id
 * @param modelConfigId model_config.id，落 agent_trace.model_id
 * @param modelProvider 模型供应商标识（如 deepseek / bailian）。仅作展示与
 *                      排障，不参与调用；baseUrl / apiKey 仍由基础 D 按
 *                      modelConfigId 提供
 * @param modelName     Agent 配置的模型标识，如 qwen-plus。与基础 D 的
 *                      model_name 冲突时以本字段为准，因为 agent_trace
 *                      落的是这个值
 * @param historyTurns  上下文历史轮数。1 轮 = 一问一答 = 2 条消息。
 *                      null = 字段未配置（走核心 E 默认 10 轮），不是 0
 *                      （0 = 明确不带历史）
 * @param workflows     绑定的工作流 id（workflow.id），已过滤 enabled 且未软删
 * @param kbs           绑定的知识库 id，已过滤未软删
 * @param plugins       绑定的插件 id（plugin.id），已过滤 enabled 且未软删
 */
public record AgentInfo(
        Long versionId,
        String systemPrompt,
        Long modelConfigId,
        String modelProvider,
        String modelName,
        Double temperature,
        Double topP,
        Integer maxTokens,
        Integer historyTurns,
        List<Long> workflows,
        List<Long> kbs,
        List<Long> plugins) {
}