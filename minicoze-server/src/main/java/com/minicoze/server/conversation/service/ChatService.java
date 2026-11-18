package com.minicoze.server.conversation.service;

import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.conversation.dto.ChatRequestDTO;

/**
 * 流式对话主编排：建上下文 → 调 Python → 转 SSE → 落库。
 *
 * 三条事务铁律（改动前必读）：
 * - 准备阶段一个事务（{@link #prepare}）：建会话 / 插 user / 插 assistant 占位 /
 *   插 agent_trace 原子完成
 * - 流式期间不开事务：流可能持续几十秒，token 在内存累加、结束后一次性回写
 * - 终态阶段一个事务（{@link #finish} / {@link #fail}）：message / agent_trace /
 *   conversation 同事务更新
 */
public interface ChatService {

    /**
     * 准备阶段（单事务）。
     *
     * 四步顺序不可调换：agent_trace.conversation_id 是 NOT NULL，须先有会话才能插链路。
     *
     * @throws com.minicoze.server.common.exception.BusinessException
     *         40000 参数非法 / 40400 会话不存在或不属于该用户 /
     *         40901 相同 traceId 已有链路记录（断网重试复用 traceId）
     */
    ChatPrepare prepare(ChatRequestDTO req, String traceId, Long userId);

    /**
     * 终态成功（单事务）。
     *
     * @param aggregatedText 内存中聚合的完整文本，不是逐 token 落库的增量
     */
    void finish(ChatPrepare prep, String aggregatedText, AgentRunSummary summary);

    /**
     * 终态成功，并记录本轮上下文压缩耗时。
     *
     * 为什么要单独记：压缩在流开始**之前**同步执行，且要再调一次模型。
     * 一旦触发，首字前就多出 1-2s。此前没有这个指标（见 docs/74 第四章 4.2）。
     *
     * @param compressCostMs 压缩耗时（毫秒）；0 表示本轮未触发压缩。
     *                       不能传 null —— null 的含义是「没测过」，与「没压缩」不同
     */
    void finish(ChatPrepare prep, String aggregatedText, AgentRunSummary summary,
                Integer compressCostMs);

    /** 终态失败（单事务）。中断、异常、超时都走这里 */
    void fail(ChatPrepare prep, String partialText, Integer code, String errorMessage);

    /**
     * 终态超时（单事务）。
     *
     * 与 {@link #fail} 的区别只在落库的状态值：trace 写 {@code TIMEOUT}、message 写 {@code FAILED}。
     * 不能复用 {@code fail} —— 那样 {@code TIMEOUT} 这个状态永远不会出现在库里，
     * 排障时分不清「模型报错」与「链路卡住超过上限」。
     *
     * @param partialText 已聚合的部分内容；超时场景拿不到流线程的缓冲，通常传空串
     */
    void timeout(ChatPrepare prep, String partialText);

    /**
     * 中断：RUNNING → ABORTED，assistant 占位转 ABORTED。
     *
     * @return true 表示本次中断抢在终态之前生效（调用方应尝试断开流）
     */
    boolean abort(String traceId, Long conversationId, Long userId);
}