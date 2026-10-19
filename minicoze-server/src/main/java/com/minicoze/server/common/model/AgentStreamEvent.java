package com.minicoze.server.common.model;

import java.util.Map;

/**
 * SSE 事件报文（7 类，见 {@code SseEventType}）。
 *
 * <p><b>放common/model 的理由</b>：前端（基础 C）直接依赖本报文结构，属跨端契约。
 * 与 {@code SseEventVO} 的区别：后者是 Java 内部的帧外壳，本类是契约本身。
 *
 * <p>🔴 <b>{@code data} 用 {@code Map<String,Object>}</b>而不是各事件一个类型——
 * 7 类事件载荷差异极大（token 是文本、tool_call 是工具名+参数、done 是 token 汇总），
 * 强类型会产出 7 个半用类。此处只保证 {@code type} 的封闭枚举，载荷由前端按 type 分支解析。
 *
 * @param type 事件类型，取 {@code SseEventType} 常量之一
 * @param data 事件载荷；无载荷的事件（如 {@code done} 之外的部分）传 null
 */
public record AgentStreamEvent(String type, Map<String, Object> data) {
}