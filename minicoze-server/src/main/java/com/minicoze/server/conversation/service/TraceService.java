package com.minicoze.server.conversation.service;

import java.util.List;

import com.minicoze.server.conversation.entity.AgentTraceEntity;
import com.minicoze.server.conversation.vo.TraceVO;

/**
 * agent_trace 写入与查询（对外调用面）。
 *
 * 本接口服务对外调用，方法必须带 userId 做归属校验。内部回调（Python 带
 * X-Trace-Id 反查）走 {@link AgentTraceQueryService}，那条刻意不加归属条件
 * （user_id 正是要查出来的）——两者互抄即为越权：对外用了内部那条，
 * 任何登录用户改 URL 就能看别人的链路。
 */
public interface TraceService {

    /**
     * 按 traceId 取链路详情。
     * @param userId 当前用户，必带；不匹配按 40400 处理
     */
    TraceVO detail(String traceId, Long userId);

    /**
     * 链路列表（当前用户，按时间倒序）。
     *
     * @param status         可选，链路状态；null / 空串表示不过滤
     * @param conversationId 可选，按会话筛选；null 表示不过滤
     * @param agentId        可选，按 Agent 筛选；null 表示不过滤
     */
    List<TraceVO> page(Long userId, String status, Long conversationId, Long agentId,
                       int limit, long offset);

    /**
     * 初始化一条 RUNNING 链路，准备阶段事务内调用。
     * 主键冲突（PG 23505）抛 DuplicateKeyException，由 ChatService 转成 40901。
     */
    void initRunning(AgentTraceEntity entity);

    /**
     * 收尾：RUNNING → 终态。
     * @return true 表示本次写入生效；false 表示已被中断接口抢先写过
     */
    boolean finish(String traceId, String status,
                   Integer promptTokens, Integer completionTokens, Integer totalTokens,
                   Integer llmCallCount, Integer toolCallCount, Integer referenceCount,
                   Integer firstTokenMs, Integer durationMs,
                   Long modelId, String modelName,
                   String errorCode, String errorMessage);

    /**
     * 收尾，并额外记录工具失败次数。
     *
     * 为什么单独加一个重载而不是改原签名：原来的 14 个参数已经很长，
     * 再加一个会让所有调用点都要改一遍（含测试桩）。
     * 不传本参数的调用方走上面那个重载，落库为 null——与改造前一致。
     *
     * @param toolFailedCount 本轮工具失败次数。null 表示调用方不提供（老路径）
     */
    boolean finish(String traceId, String status,
                   Integer promptTokens, Integer completionTokens, Integer totalTokens,
                   Integer llmCallCount, Integer toolCallCount, Integer toolFailedCount,
                   Integer referenceCount,
                   Integer firstTokenMs, Integer durationMs,
                   Long modelId, String modelName,
                   String errorCode, String errorMessage);

    /** 中断：RUNNING → ABORTED。幂等 */
    boolean abort(String traceId, Long userId);
}