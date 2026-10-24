package com.minicoze.server.conversation.vo;

import java.util.Map;

 /**
 * SSE 帧外壳 {code, message, data}。
 *
 * 与 common.model.AgentStreamEvent 的区别：后者是跨端报文契约，
 * 本类是 Java 对前端的封装——额外带 code/message 让前端统一处理错误，
 * 不必自己解析 type=error 帧的内容。
 *
 * @param type 事件类型，取 SseEventType 常量
 * @param data 事件载荷
 */
public record SseEventVO(Integer code, String message, SsePayload data) {

    /** 载荷刻意不强类型化：7 类事件形态差异极大，强类型会产出 7 个半用类 */
    public record SsePayload(String type, Map<String, Object> data) {
    }

    /** 成功帧 */
    public static SseEventVO ok(String type, Map<String, Object> data) {
        return new SseEventVO(0, "ok", new SsePayload(type, data));
    }

    /** 失败帧。用业务错误码，前端据 code 决定提示文案 */
    public static SseEventVO fail(int code, String message) {
        return new SseEventVO(code, message, new SsePayload("error", null));
    }
}
