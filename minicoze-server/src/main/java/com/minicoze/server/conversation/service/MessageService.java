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

    /** 历史分页（游标式，按 seq 倒序） */
    MessagePageVO pageByConversation(Long conversationId, Integer cursor, int limit);

    /**
     * 取会话中最近的若干条消息，**按 seq 正序返回**（组装模型上下文用）。
     *
     * 🔴 与 {@link #pageByConversation} 的区别：那个是 DESC（分页给前端看，
     * 最新的在前）；这个是 ASC —— 上下文必须按时间正序，
     * 倒序会让模型看到「答完再问」的对话。
     *
     * @param limit 取最近多少条（按 seq 从大到小取）
     */
    java.util.List<MessageEntity> listRecentByConversation(Long conversationId, int limit);

    /** 按 trace_id 反查本次链路产生的消息（链路详情用） */
    java.util.List<MessageEntity> listByTraceId(String traceId);
}
