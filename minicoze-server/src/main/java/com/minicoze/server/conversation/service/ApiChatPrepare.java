package com.minicoze.server.conversation.service;

import java.util.List;

import com.minicoze.server.common.exception.AgentRuntimeContext;
import com.minicoze.server.common.exception.agent.AgentInfo;

/**
 * 外部链路准备阶段的产物。
 *
 * 与 {@link ChatPrepare} 分开：主链路要打包 conversationId / messageId / seq
 * （落三张表），外部链路只落 agent_trace，塞一起会让一半字段恒为 null。
 *
 * @param agentInfo 配置快照，systemPrompt 已合并调用方传入的 system；null = 核心 A 未接入
 * @param inputText 本轮用户输入（最后一条 user，已截断 4000）
 * @param history   本轮之前的历史，不含本轮输入——buildContext() 会自己把 content
 *                  追加成最后一条 USER，这里再带会发两遍
 */
public record ApiChatPrepare(
        String traceId,
        Long agentId,
        Long userId,
        AgentInfo agentInfo,
        String inputText,
        List<AgentRuntimeContext.AgentMessage> history) {
}