package com.minicoze.server.agent.service.impl;

import com.minicoze.server.agent.service.AgentService;
import org.springframework.stereotype.Service;

/**
 * {@link AgentService} 的临时桩实现。
 *
 * <p>🔴 <b>临时桩</b>：核心 A 交付真实实现后整份替换。
 * 当前一律返回「无引用」，语义上等价于「没有任何 Agent 版本引用模型配置」，
 * 因此模型配置可以被删除 —— 在 Agent 模块落地前这是可接受的，
 * 但也意味着「删除模型配置会误伤 Agent 引用」这一保护暂时不存在。
 *
 * <p>TODO(核心A)：交付真实 {@code AgentService} 时<b>整份替换</b>本类，
 * 不要在此基础上改造成「半真半假」的实现。
 *
 * <p>⚠️ <b>已知风险（联调群已需声明）</b>：桩恒返回 false ⇒
 * 「删除被 Agent 引用的模型配置」的保护实际不存在，任何模型配置都能删；
 * 删后引用它的 Agent 运行时会拿到 40401。真实实现到位前属预期行为。
 */
@Service
public class AgentServiceImpl implements AgentService {

    @Override
    public boolean existsModelConfigReference(Long modelConfigId) {
        return false;
    }
}
