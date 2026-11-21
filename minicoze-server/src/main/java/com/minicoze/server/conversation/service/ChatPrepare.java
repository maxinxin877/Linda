package com.minicoze.server.conversation.service;

import com.minicoze.server.common.model.agent.AgentInfo;

/**
 * 准备阶段的产物：一次「发送」在事务内落库后能拿到的全部句柄。
 *
 * 用 record 而非散装参数：流式可能持续几十秒，分多次传参易错序漏传；
 * 打包成不可变对象后，流式与终态两阶段拿到的是同一份快照。
 *
 * @param conversationId    会话 id
 * @param agentId           Agent id
 * @param userId            会话归属用户（从 JWT 解析，非前端入参）
 * @param userMessageId     本轮 user 消息 id
 * @param assistantMessageId assistant 占位消息 id，流末 UPDATE 的目标
 * @param assistantSeq      assistant 占位的 seq
 * @param traceId           本次链路 id
 * @param isNewConversation 是否本次新建（决定要不要异步生成标题）
 * @param userContent       本轮用户输入的完整文本，直接发给模型（已按 4000 字上限截断）
 * @param firstUserText     首句文本（30 字），仅用于异步生成会话标题
 * @param agentInfo         核心 A 的配置快照。一次对话只查一次，后续
 *                          historyTurns / buildContext 全部复用；null = 未接入
 * @param prepareCostMs     prepare 阶段的耗时（毫秒）。
 *
 *        为什么要在 prepare 里测、却带到终态才落库：prepare 跑在**请求线程**且持会话行锁，
 *        这段时间前端连 start 帧都收不到，是完全的空白期。此前没有任何指标能看到它，
 *        所以「首字慢」到底是不是 prepare 造成的，只能靠猜（docs/74 第四章）。
 *
 *        🔴 不能放进 agent_trace.metadata：那一列描述的是整轮链路（工具、模型等），
 *        prepare 是链路的**前奏**，混进去会让 metadata 语义变模糊；
 *        而且 metadata 在 prepare 结束时还没定稿。
 */
public record ChatPrepare(
        Long conversationId,
        Long agentId,
        Long userId,
        Long userMessageId,
        Long assistantMessageId,
        int assistantSeq,
        String traceId,
        boolean isNewConversation,
        String userContent,
        String firstUserText,
        AgentInfo agentInfo,
        int prepareCostMs) {
}