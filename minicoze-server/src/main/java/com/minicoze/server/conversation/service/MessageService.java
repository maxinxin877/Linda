package com.minicoze.server.conversation.service;

import com.minicoze.server.conversation.vo.MessagePageVO;
import com.minicoze.server.conversation.entity.MessageEntity;

/** 消息写入与状态流转（STREAMING → 终态）。 */
public interface MessageService {

    /** 插入一条消息。seq 由 {@link SeqAllocatorService} 分配好一并传入 */
    void insert(MessageEntity message);

    /**
     * assistant 占位消息收尾：STREAMING → 终态。
     *
     * @return true 表示写入成功；false 表示已被中断接口抢先写过终态，本次放弃
     */
    boolean completeAssistant(Long messageId, String content, String model, String tokenUsageJson,
                             String status, Integer latencyMs, Integer ttftMs, String errorMessage);

    /** 标记失败终态 */
    boolean failAssistant(Long messageId, String errorMessage);

    /**
     * 把某条 trace 下的 assistant 消息从 STREAMING 收尾为 ABORTED。
     *
     * <p>供中断接口使用：{@code agent_trace} 与 {@code message} 的终态必须同步写，
     * 只改一边会出现「trace=ABORTED 但 message=COMPLETED」的矛盾状态。
     *
     * <p>🔴 带 {@code AND status='STREAMING'} 乐观校验：已完成的消息不能被改写成中断。
     *
     * @return 影响行数。0 表示该 trace 没有 STREAMING 状态的消息（已终态或不存在）
     */
    int abortAssistantByTraceId(String traceId);

    /**
     * 中断收尾，并保留已生成的部分内容。
     *
     * <p>供<b>流线程</b>调用：它持有 token 聚合缓冲，能把用户已经看到的那部分留住。
     * 而 stop 线程拿不到缓冲，只能走上面不带内容的版本（不覆盖已有内容）。
     *
     * @param partialText 已生成的部分文本；传空串等价于不覆盖
     * @return 影响行数。0 表示该 trace 没有 STREAMING 状态的消息
     */
    int abortAssistantByTraceId(String traceId, String partialText);

    /** 历史分页（游标式，按 seq 倒序） */
    MessagePageVO pageByConversation(Long conversationId, Integer cursor, int limit);

    /**
     * 取会话中最近若干条消息，按 seq 正序返回（组装模型上下文用）。
     *
     * 🔴 与 {@link #pageByConversation} 的区别：那个是 DESC（分页给前端，最新在前）；
     * 这个必须 ASC——倒序会让模型看到「答完再问」的对话。
     *
     * @param limit 取最近多少条（按 seq 从大到小取）
     */
    java.util.List<MessageEntity> listRecentByConversation(Long conversationId, int limit);

    /** 按 trace_id 反查本次链路产生的消息（链路详情用） */
    java.util.List<MessageEntity> listByTraceId(String traceId);
}