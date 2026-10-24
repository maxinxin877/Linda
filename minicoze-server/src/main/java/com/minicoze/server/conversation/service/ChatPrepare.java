package com.minicoze.server.conversation.service;

 /**
 * 准备阶段的产物：一次「发送」在事务内落库后能拿到的全部句柄。
 *
 * 🔴 为什么用 record 而不是散装参数：流式可能持续几十秒，
 * 分多次传参容易传错顺序或漏传；打包成不可变对象后，
 * 流式与终态两阶段拿到的是同一份快照。
 *
 * @param conversationId 会话 id
 * @param agentId        Agent id
 * @param userId         会话归属用户（从 JWT 解析，非前端入参）
 * @param userMessageId  本轮 user 消息 id
 * @param assistantMessageId assistant 占位消息 id，流末 UPDATE 的目标
 * @param assistantSeq   assistant 占位的 seq
 * @param agentVersionId 本次用的 Agent 版本 id，写进两条 message
 * @param traceId        本次链路 id
 * @param isNewConversation 是否是本次新建的会话（决定要不要异步生成标题）
 * @param firstUserText  首句文本，用于异步生成标题
 */
public record ChatPrepare(
        Long conversationId,
        Long agentId,
        Long userId,
        Long userMessageId,
        Long assistantMessageId,
        int assistantSeq,
        Long agentVersionId,
        String traceId,
        boolean isNewConversation,
        String firstUserText) {
}
