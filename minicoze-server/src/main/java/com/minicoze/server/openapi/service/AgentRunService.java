package com.minicoze.server.openapi.service;

import com.minicoze.server.openapi.AgentSseFrame;
import com.minicoze.server.openapi.dto.RunRequestDTO;
import reactor.core.publisher.Flux;

/**
 * Agent 执行源：产出 SSE 帧流。
 *
 * 🔑 /run 与 /stream 共用这一个方法：核心 E 只有流式接口，
 * 同步 /run 由核心 D 侧把帧聚合成 JSON（接口文档 §2.1 实现方式）。
 * 所以这里不要再设计一个 run() 方法，否则同步链路会重复实现一遍。
 *
 * userId 由调用方（Controller）从 API Key 身份上下文取好后传入，
 * 本接口不自己读 —— 因为实现内部运行在 reactor 线程，ThreadLocal 拿不到。
 */
public interface AgentRunService {

    /**
     * @param userId  Key 归属用户，将来放进调核心 E 的 X-User-Id 头（仅权限校验、不落库）
     * @param agentId 目标 Agent（19 位雪花，字符串传）
     */
    Flux<AgentSseFrame> stream(Long userId, String agentId, RunRequestDTO request);

    default Flux<AgentSseFrame> stream(Long userId, String agentId, RunRequestDTO request,
                                       Long publishedVersionId) {
        return stream(userId, agentId, request);
    }
}
