package com.minicoze.server.agent.service;

/**
 * 删除 Agent 时的会话清理端口。
 *
 * 为什么要有这一层：会话与消息归核心 E（conversation 模块），
 * 而删除 Agent 的入口在核心 A（agent 模块）。让 agent 直接调 ConversationService
 * 会造成 agent 与 conversation 双向依赖 —— conversation 侧本来就要读 Agent 配置。
 *
 * 所以方向固定在 adapter 上：本接口定义在调用方（agent），
 * 由 conversation 模块提供实现。agent 只认这个接口，不认识 ConversationService。
 *
 * 实现方未接入（容器里没有 Bean）时，删除 Agent 仍然成功，只是不清理会话 ——
 * 这比让「删 Agent」因为会话模块缺席而整体失败要好。
 */
public interface AgentConversationCleaner {

    /**
     * 把某个 Agent 名下的全部活跃会话移入回收站。
     *
     * 用软删而非物理删除：Agent 本身是软删，两者对等，误删还能从回收站恢复。
     *
     * @param agentId 被删除的 Agent
     * @param userId  Agent 的创建者，写入会话的 deleted_by
     * @return 移入回收站的会话条数
     */
    int moveConversationsToRecycleBin(Long agentId, Long userId);
}
