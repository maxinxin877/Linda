package com.minicoze.server.conversation.service;

import java.util.function.Consumer;

import com.minicoze.server.common.model.AgentStreamEvent;
import com.minicoze.server.conversation.dto.AgentRunRequestDTO;

 /**
 * 链路 B：Java → Python（NDJSON 流式）。
 *
 * 协议：POST /internal/agent/run，响应 NDJSON（一行一个 JSON）。
 * Java 侧用 readLine() + readTree() 逐行解析，不需要处理
 * event:/data: 分帧——那是 SSE 格式，本链路用裸 NDJSON。
 *
 * 🔴 必须逐帧回调而非等全部收完：要转成 SSE 推给前端，
 * 等收完再推会让用户看到「转圈几十秒然后一次性出现全文」。
 */
public interface PythonAgentClientService {

     /**
     * 调用 Python 并逐帧回调。
     *
     * 回调线程：在调用方线程同步执行（调用方需自行切到异步线程池）。
     *
     * @param request  请求体（context + 限流参数）
     * @param onEvent  逐帧回调，收到即调；不可抛异常——抛出将中断流
     * @throws com.minicoze.server.common.exception.BusinessException
     *         连接失败 / 非 2xx / 流中断时抛 UPSTREAM_ERROR(50201)；
     *         超时抛 AGENT_TIMEOUT(50401)
     */
    void run(AgentRunRequestDTO request, Consumer<AgentStreamEvent> onEvent);
}
