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

    /**
     * 收尾，并额外记录思考 token 与结束原因。
     *
     * 为什么要落这两列：推理模型的思考过程与正文共用 max_tokens，长推理会把预算吃光，
     * finish_reason 变成 length 而正文为空。此前 agent_trace 只记 status=SUCCEEDED，
     * 链路页完全看不出这一轮被截断了，只能靠 first_token_ms 是否等于 duration_ms 去猜。
     *
     * 沿用重载而不是改签名：参数越来越多，改签名会让所有调用点与测试桩一起改。
     *
     * @param reasoningTokens 思考 token 数；老路径不传时记 0
     * @param finishReason    结束原因。null 表示未知（历史数据或调用方不提供），
     *                        不能填 stop —— 那会把老数据伪装成「正常结束且未截断」
     */
    boolean finish(String traceId, String status,
                   Integer promptTokens, Integer completionTokens, Integer totalTokens,
                   Integer llmCallCount, Integer toolCallCount, Integer toolFailedCount,
                   Integer referenceCount,
                   Integer firstTokenMs, Integer durationMs,
                   Long modelId, String modelName,
                   String errorCode, String errorMessage,
                   Integer reasoningTokens, String finishReason);

    /**
     * 收尾，并额外记录首响应时间（首个任意 token，含思维链）。
     *
     * 为什么要与 firstTokenMs 并存：firstTokenMs 是「答案开始输出」，
     * firstReasoningMs 是「屏幕上有反应」。推理模型思考 10s 才出答案时，
     * 两者相差 10s，而用户感知的是前者。只记一个数字无法区分
     * 「模型在思考」与「模型卡住了」这两种完全不同的体验（见 docs/74 第三章）。
     *
     * 沿用重载而不是改签名：这是一贯做法，避免所有调用点与测试桩一起改。
     *
     * @param firstReasoningMs 首个任意 token 的毫秒数；null 表示调用方不提供，
     *                         落库为 null（不能拿 firstTokenMs 顶替，那是伪造数据）
     */
    boolean finish(String traceId, String status,
                   Integer promptTokens, Integer completionTokens, Integer totalTokens,
                   Integer llmCallCount, Integer toolCallCount, Integer toolFailedCount,
                   Integer referenceCount,
                   Integer firstTokenMs, Integer durationMs,
                   Long modelId, String modelName,
                   String errorCode, String errorMessage,
                   Integer reasoningTokens, String finishReason,
                   Integer firstReasoningMs);

    /**
     * 收尾，并额外记录上下文压缩耗时。
     *
     * 为什么压缩耗时要在**收尾**时才写：压缩发生在流式线程的 context.build() 里，
     * 那时 prepare 已经结束、trace 行也已经插入。只能在收尾时补写。
     *
     * @param compressCostMs 压缩耗时（毫秒）；0 表示本轮未触发压缩，
     *                       null 表示调用方不提供（落库为 null，与历史数据同义）
     */
    boolean finish(String traceId, String status,
                   Integer promptTokens, Integer completionTokens, Integer totalTokens,
                   Integer llmCallCount, Integer toolCallCount, Integer toolFailedCount,
                   Integer referenceCount,
                   Integer firstTokenMs, Integer durationMs,
                   Long modelId, String modelName,
                   String errorCode, String errorMessage,
                   Integer reasoningTokens, String finishReason,
                   Integer firstReasoningMs, Integer compressCostMs);

    /**
     * 收尾，并额外记录「本轮是否一个 token 都没产出」。
     *
     * 为什么需要这个布尔：无 token 时两个时间字段都会兜底成 durationMs，
     * 于是 {@code firstTokenMs == durationMs} 既可能是「单 token 回答」，
     * 也可能是「压根没出内容」。后者是质量问题，只看时间戳区分不了（见 docs/75 问题四）。
     *
     * @param noToken true = 本轮没有任何 token；null = 调用方不提供（落库保留默认 false）
     */
    boolean finish(String traceId, String status,
                   Integer promptTokens, Integer completionTokens, Integer totalTokens,
                   Integer llmCallCount, Integer toolCallCount, Integer toolFailedCount,
                   Integer referenceCount,
                   Integer firstTokenMs, Integer durationMs,
                   Long modelId, String modelName,
                   String errorCode, String errorMessage,
                   Integer reasoningTokens, String finishReason,
                   Integer firstReasoningMs, Integer compressCostMs, Boolean noToken);

    /** 中断：RUNNING → ABORTED。幂等 */
    boolean abort(String traceId, Long userId);
}