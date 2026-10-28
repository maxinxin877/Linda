package com.minicoze.server.agent.service;

/**
 * Agent 模块（核心 A）对其它模块暴露的只读查询能力。
 *
 * <p>🔴 <b>临时桩</b>：核心 A 尚未交付 Agent 模块（仓库内所有分支都没有
 * {@code agent/service/AgentService}），而基础 D（模型管理）在删除模型配置前
 * 需要反查「是否还有 Agent 版本引用它」，依赖本接口。
 *
 * <p>本桩只按模型管理当前的调用方式提供
 * {@link #existsModelConfigReference(Long)} 一个方法，语义为「无引用」，
 * 等核心 A 交付真实实现后应整份替换，<b>不要</b>在此基础上追加方法。
 *
 * <p>TODO(核心A)：交付真实实现时整份替换本接口与实现类。
 */
public interface AgentService {

    /**
     * 是否存在引用了该模型配置的 Agent 版本。
     *
     * @param modelConfigId 模型配置 ID
     * @return true 表示仍被引用，删除模型配置应当被拒绝
     */
    boolean existsModelConfigReference(Long modelConfigId);
}
