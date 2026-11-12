package com.minicoze.server.conversation.service;

import com.minicoze.server.conversation.dto.ApiChatRequestDTO;

/**
 * 外部 API / SDK 链路编排（SDK_API）。
 *
 * 与 {@link ChatService} 的区别只有三处，但决定了不能合并：
 * 只落 agent_trace（不落 conversation / message）；userId 来自 X-User-Id 头而非 JWT；
 * 无会话（conversation_id 恒 null）。三条事务铁律同样适用，只是参与的表少两张。
 */
public interface ApiChatService {

    /**
     * 铁律①：准备阶段单事务，只插 agent_trace 一行。
     *
     * Agent 版本硬编码取正式版 {@code find(agentId, false)}——草稿是半成品，
     * 不能暴露给外部流量。
     *
     * 越权校验：{@code createdBy != userId} 抛 40300——api_key 只证明「你是谁」，
     * 不证明「Agent 是你的」。{@code createdBy} 为 null 时放行：本地 dev 通道
     * 没有 Agent 表，判 null 拒绝会把上游少一个字段放大成全部不可用。
     *
     * @throws com.minicoze.server.common.exception.BusinessException
     *         40000 参数非法 / 40300 越权 / 40400 Agent 不存在 / 40903 未发布 /
     *         40401 模型配置不可用 / 40901 traceId 重复
     */
    ApiChatPrepare begin(ApiChatRequestDTO req, String traceId, Long userId);

    /**
     * 铁律③：终态成功单事务。
     *
     * 不写 message 表，故无「被中断抢先收尾」判断——trace.finish() 自带
     * {@code WHERE status='RUNNING'}，靠影响行数判重。
     *
     * @param aggregatedText 只为与主链路签名对齐，不落库
     */
    void finish(ApiChatPrepare prep, String aggregatedText, AgentRunSummary summary);

    /** 铁律③：终态失败单事务。 */
    void fail(ApiChatPrepare prep, Integer code, String errorMessage);

    /** 铁律③：终态超时单事务。写 TIMEOUT 而非 FAILED，否则排障时与模型报错无法区分。 */
    void timeout(ApiChatPrepare prep);

    /**
     * 中断：把仍在 RUNNING 的链路落成 ABORTED。
     *
     * <p>为什么要与浏览器链路对齐：调用方断连（关连接、超时、进程退出）是**正常现象**，
     * 不是服务端故障。此前这条链路在 onError 里直接写 FAILED + 50201，
     * 于是同一个「客户端走了」在两张表里得到两种状态，失败率统计永远不可比。
     *
     * <p>返回 false 表示链路已不是 RUNNING（多半是 stop 或流线程先收尾），
     * 此时调用方应退回 fail 兜底 —— 那种情况下确实不是单纯的客户端断连。
     *
     * @return true = 本次成功把 RUNNING 改成 ABORTED
     */
    boolean abort(ApiChatPrepare prep);
}