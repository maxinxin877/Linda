package com.minicoze.server.conversation.service.impl;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.minicoze.server.common.constant.SseEventType;
import com.minicoze.server.conversation.service.SseEventPublisher;
import com.minicoze.server.conversation.vo.SseEventVO;
import com.minicoze.server.security.TraceIdContext;

/** {@link SseEventPublisher} 实现。 */
@Service
public class SseEventPublisherImpl implements SseEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(SseEventPublisherImpl.class);

    @Override
    public void sendStart(SseEmitter emitter, Long conversationId, Long userMessageId,
                          Long assistantMessageId, int assistantSeq, String traceId) {
        Map<String, Object> data = new LinkedHashMap<>();
        // 🔴 id 直接放 Long：JacksonConfig 全局把 Long 序列化成字符串，
        //    JSON 形态与之前（手工 String.valueOf）完全一致，前端无感。
        data.put("conversationId", conversationId);
        data.put("userMessageId", userMessageId);
        data.put("assistantMessageId", assistantMessageId);
        data.put("assistantSeq", assistantSeq);
        data.put("traceId", traceId);
        send(emitter, SseEventVO.ok(SseEventType.START, data));
    }

    @Override
    public void sendToken(SseEmitter emitter, String text, boolean reasoning) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("text", text == null ? "" : text);
        if (reasoning) {
            // 🔴 思维链标记：前端据此区别渲染，且不并入正文
            data.put("reasoning", Boolean.TRUE);
        }
        send(emitter, SseEventVO.ok(SseEventType.TOKEN, data));
    }

    @Override
    public void sendToolCall(SseEmitter emitter, Map<String, Object> data) {
        send(emitter, SseEventVO.ok(SseEventType.TOOL_CALL, data));
    }

    @Override
    public void sendToolResult(SseEmitter emitter, Map<String, Object> data) {
        send(emitter, SseEventVO.ok(SseEventType.TOOL_RESULT, data));
    }

    @Override
    public void sendReference(SseEmitter emitter, Map<String, Object> data) {
        send(emitter, SseEventVO.ok(SseEventType.REFERENCE, data));
    }

    @Override
    public void sendDone(SseEmitter emitter, Map<String, Object> data) {
        send(emitter, SseEventVO.ok(SseEventType.DONE, data));
    }

    @Override
    public void sendError(SseEmitter emitter, int code, String message) {
        send(emitter, SseEventVO.fail(code, message));
    }

     /**
     * 底层发送。
     *
     * 🔴 所有异常都吞掉：SSE 响应一旦提交，抛异常对用户没有意义，
     * 只会让日志出现一条看不懂的栈。典型场景：用户刷新页面/ 关掉标签，
     * 此时客户端已断开，写入必然抛 IOException ——这是正常现象不是错误。
     */
    private void send(SseEmitter emitter, SseEventVO event) {
        if (emitter == null) {
            return;
        }
        try {
            emitter.send(SseEmitter.event()
                    .name(event.data().type())
                    .data(event, org.springframework.http.MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException ex) {
            // 客户端断开属于常态（用户刷新、切页、关标签），记 debug 不记 warn，避免噪声
            log.debug("[sse] 帧发送中断（客户端可能已断开）traceId={} type={}",
                    TraceIdContext.get(), event.data().type());
        } catch (Exception ex) {
            log.warn("[sse] 帧发送异常 traceId={} type={}",
                    TraceIdContext.get(), event.data().type(), ex);
        }
    }
}
