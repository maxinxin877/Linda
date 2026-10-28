package com.minicoze.server.openapi;

/**
 * 一条 SSE 帧的内部表示。
 *
 * <p>🔴 <b>json 保持字符串、不反序列化</b>：核心 D 对 /stream 是<b>纯透传</b>，
 * 不改写任何字段名/值（接口文档 §2.2 关键约定）。解析只在 /run 聚合时发生，
 * 两条路径互不干扰。
 *
 * <p>event 取值：start / token / tool_call / tool_result / reference / done / error。
 */
public record AgentSseFrame(

        String event,
        String json
) {
}
