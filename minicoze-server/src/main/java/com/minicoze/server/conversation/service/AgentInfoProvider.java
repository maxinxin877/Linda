package com.minicoze.server.conversation.service;

import com.minicoze.server.common.model.agent.AgentInfo;

/**
 * Agent 配置提供者（核心 A 实现）。
 *
 * 用 {@code ObjectProvider.getIfAvailable()} 注入：核心 A 未接入时返回 null，
 * 核心 E 走占位逻辑，不能让应用起不来。
 */
public interface AgentInfoProvider {

    /**
     * 取 Agent 当前生效版本的完整配置。
     *
     * @param agentId   核心 A 的 agent.id
     * @param isPreview true = 草稿版本（试聊），false = 发布版本
     * @return 配置快照；核心 A 未接入时返回 null
     * @throws com.minicoze.server.common.exception.BusinessException
     *         40400 Agent 不存在 / 40903 Agent 尚未发布（发布版本为空时必须抛，不能带 null 继续跑）
     */
    AgentInfo find(Long agentId, boolean isPreview);
}