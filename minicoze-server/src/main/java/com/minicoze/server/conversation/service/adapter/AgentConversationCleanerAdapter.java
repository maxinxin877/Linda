package com.minicoze.server.conversation.service.adapter;

import org.springframework.stereotype.Component;

import com.minicoze.server.agent.service.AgentConversationCleaner;
import com.minicoze.server.conversation.service.ConversationService;

/**
 * {@link AgentConversationCleaner} 实现：把核心 A 的删除动作翻译成本模块的会话软删。
 *
 * 与 AgentInfoAdapter 方向相反，但同样是 adapter 层把跨模块调用收在一处：
 * 核心 A 只需要知道「有个端口能清会话」，不需要认识 ConversationService；
 * 本模块以后改会话存储方式，核心 A 一行不用动。
 *
 * 全项目里只有 adapter 目录下的类允许 import 队友模块。
 */
@Component
public class AgentConversationCleanerAdapter implements AgentConversationCleaner {

    private final ConversationService conversationService;

    public AgentConversationCleanerAdapter(ConversationService conversationService) {
        this.conversationService = conversationService;
    }

    @Override
    public int moveConversationsToRecycleBin(Long agentId, Long userId) {
        return conversationService.moveAllToRecycleBinByAgent(agentId, userId);
    }
}
