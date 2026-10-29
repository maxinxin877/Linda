package com.minicoze.server.modelmanagement.service;

/**
 * Agent 引用反查端口（核心 D 声明，核心 A 适配）。
 *
 * 删模型配置前要回答一个问题：还有没有 Agent 版本在引用它？
 * 被引用的模型一旦软删，那些 Agent 会在运行时取不到模型连接，表现为
 * 「某个 Agent 突然全挂」，且错误点离删除动作很远，极难排查。所以删除前必须拦。
 *
 * 🔴 为什么建端口而不是直接注入核心 A 的 {@code AgentService}：
 * 模型管理依赖 Agent 模块的整体 API（create/update/发布/版本…）太粗，
 * 本模块只想知道「有没有引用」这一个布尔值。端口在此声明，
 * 依赖方向是「核心 D ← 核心 A 的适配器」，不会反向耦合。
 *
 * 接入方式：核心 A 已合入（g-jiayuan 分支），适配器
 * {@code com.minicoze.server.agent.adapter.AgentReferencePortAdapter} 把本端口
 * 转接到 {@code AgentService#existsModelConfigReference}，本模块代码不用改。
 */
public interface AgentReferencePort {

    /**
     * 是否还有 Agent 版本引用该模型配置。
     *
     * @param modelConfigId 模型配置 id（{@code model_config.id}）
     * @return true = 仍被引用，禁止删除
     */
    boolean existsModelConfigReference(Long modelConfigId);
}