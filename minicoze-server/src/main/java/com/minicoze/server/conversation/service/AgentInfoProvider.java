package com.minicoze.server.conversation.service;

import com.minicoze.server.common.model.agent.AgentInfo;

/**
 * Agent 配置提供者（核心 A 实现）。
 *
 * 2026-10-29：核心 A 已合入，实现为
 * {@code conversation/service/adapter/AgentInfoAdapter}
 * （转接 {@code AgentService#getRuntimeConfig}），本接口已常驻容器。
 *
 * 仍用 {@code ObjectProvider.getIfAvailable()} 注入是**防御性**的：provider 万一被摘掉
 * 或返回 null，核心 E 走占位逻辑降级，不能让应用起不来、也不能 NPE 打断整条对话。
 */
public interface AgentInfoProvider {

    /**
     * 取 Agent 当前生效版本的完整配置。
     *
     * @param agentId   核心 A 的 agent.id
     * @param isPreview true = 草稿版本（试聊），false = 发布版本
     * @return 配置快照；provider 未返回时可能为 null，调用方须按「空配置」降级
     * @throws com.minicoze.server.common.exception.BusinessException
     *         40400 Agent 不存在 / 40903 Agent 尚未发布（发布版本为空时必须抛，不能带 null 继续跑）
     */
    AgentInfo find(Long agentId, boolean isPreview);

    default AgentInfo find(Long agentId, boolean isPreview, Long publishedVersionId) {
        return find(agentId, isPreview);
    }
}
