package com.minicoze.server.modelmanagement.service.adapter;

import org.springframework.stereotype.Component;

import com.minicoze.server.agent.service.AgentService;
import com.minicoze.server.modelmanagement.service.AgentReferencePort;

/**
 * 把模型管理声明的 {@link AgentReferencePort} 转接到核心 A 的 {@code AgentService}。
 *
 * 放在本模块包内而不是 {@code agent} 包内：依赖方向是「核心 D ← 核心 A」，
 * 适配器属于消费方（D），这样既不改核心 A 的代码，也不给 A 增加对本模块的认知。
 * 与 {@code conversation/service/adapter/} 下几个适配器同一套路。
 *
 * 核心 A 已合入（g-jiayuan 分支），本适配器常驻容器，
 * 因此 {@code ModelConfigServiceImpl} 可以直接注入端口而不用 ObjectProvider 判空。
 */
@Component
public class AgentReferencePortAdapter implements AgentReferencePort {

    private final AgentService agentService;

    public AgentReferencePortAdapter(AgentService agentService) {
        this.agentService = agentService;
    }

    @Override
    public boolean existsModelConfigReference(Long modelConfigId) {
        // 反查 agent_version.model_config_id：任一版本还引用着就不允许删
        return agentService.existsModelConfigReference(modelConfigId);
    }
}