package com.minicoze.server.modelmanagement.service;

/**
 * Agent 引用反查端口（核心 D 预留，等核心 A 实现）。
 *
 * <p>删模型配置前要回答一个问题：<b>还有没有 Agent 版本在引用它？</b>
 * 被引用的模型一旦软删，那些 Agent 会在运行时取不到模型连接，表现为
 * 「某个 Agent 突然全挂」，且错误点离删除动作很远，极难排查。所以删除前必须拦。
 *
 * <p>🔴 <b>为什么建端口而不是直接注入核心 A 的 {@code AgentService}</b>：
 * <ul>
 *   <li>跨模块只允许调对方 Service 接口，但<b>本仓当前没有 {@code agent} 包</b>——
 *       核心 A（甘家源）的分支还没合进来，直接 import 会编译不过；</li>
 *   <li>即便合并后有了该类，模型管理依赖 Agent 模块的整体 API（create/update/
 *       发布/版本…）也过粗，本模块只想知道「有没有引用」这一个布尔值；</li>
 *   <li>端口在此声明，依赖方向是「核心 D ← 核心 A 的适配器」，不会反向耦合。</li>
 * </ul>
 *
 * <p><b>接入方式</b>：核心 A 落地后在 {@code agent} 包内加一个
 * {@code @Component} 实现本接口（内部查 {@code agent_version.model_config_id}），
 * 本模块代码一行不用改。
 *
 * <p>🔴 <b>未接入时的行为是「跳过校验」而不是「拒绝删除」</b>：当前容器里没有实现，
 * {@code ObjectProvider.getIfAvailable()} 返回 null。若此时拒绝删除，整个删除功能
 * 在核心 A 合并前完全不可用；而跳过校验的最坏后果只是「删了被引用的模型」，
 * 属于联调期可接受的风险。核心 A 合并后本校验自动生效。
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