package com.minicoze.server.conversation.service;

import java.util.function.Consumer;

import com.minicoze.server.common.model.AgentStreamEvent;
import com.minicoze.server.conversation.dto.AgentRunRequestDTO;

/**
 * 链路 B：Java → Python（NDJSON 流式）。
 *
 * <p>协议：{@code POST /internal/agent/run}，响应 NDJSON（一行一个 JSON），Java 侧按行解析——
 * 不需要处理 {@code event:/data:} 分帧，那是 SSE 格式，本链路用裸 NDJSON。
 *
 * <p>🔴 必须逐帧回调而非等收完：要转成 SSE 推前端，等收完会让用户看到
 * 「转圈几十秒然后一次性出现全文」。
 */
public interface PythonAgentClientService {

    /**
     * 调用 Python 并逐帧回调。
     *
     * <p>方法在调用方线程<b>同步阻塞</b>直到流结束，调用方需自行切到异步线程池。
     *
     * <p>返回取消句柄，让调用方可以在<b>另一个线程</b>中断这条流（用户点停止、客户端断开）。
     * 不返回句柄的话，中断只能改数据库状态，到 Python 的连接仍会跑完整个生成过程。
     *
     * @param request 请求体（context + 限流参数）
     * @param onEvent 逐帧回调，收到即调；抛出不会中断流（已内部吞掉）
     * @return 取消句柄；流已结束或未建立时返回 {@link StreamCancelHandle#NONE}
     * @throws com.minicoze.server.common.exception.BusinessException
     *         连接失败 / 非 2xx / 流中断 → UPSTREAM_ERROR(50201)；超时 → AGENT_TIMEOUT(50401)
     */
    StreamCancelHandle run(AgentRunRequestDTO request, Consumer<AgentStreamEvent> onEvent);

    /**
     * 按 traceId 中断一条正在进行的流。
     *
     * <p>由「用户点停止」调用，与 {@code run()} 不在同一线程。先由 Service 侧
     * 把 trace/message 写成 ABORTED，再调本方法断开与 Python 的连接——
     * 顺序反过来会出现「连接已断但数据库还是 RUNNING」的窗口。
     *
     * @return {@code true} = 确实找到并取消了；{@code false} = 该 traceId 无进行中的流
     *         （多半已自然结束，属正常情况）
     */
    boolean cancelByTraceId(String traceId);
}