package com.minicoze.server.conversation.service;

import java.util.Map;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.minicoze.server.conversation.vo.SseEventVO;

 /**
 * SSE 帧推送，7 类事件的统一出口。
 *
 * 🔴 start 帧由本模块发，其余 6 类由 Python 发：
 * conversationId / messageId / seq 必须等三张表落库后才确定，Python 无法知晓。
 *
 * ⚠️ 所有方法都不能抛异常：SSE 响应一旦提交，后续抛异常只会让日志出现
 * 无意义的栈，用户侧表现为「流莫名断掉但没说为什么」。故内部全部 try-catch 吞掉。
 */
public interface SseEventPublisher {

     /**
     * start 帧：下发 conversationId / messageId / seq。
     *
     * 🔴 必须第一个发：前端拿到 conversationId 才能创建消息气泡，
     * 且此时三行已落库，用户刷新页面也能看到占位消息。
     */
    void sendStart(SseEmitter emitter, Long conversationId, Long userMessageId,
                   Long assistantMessageId, int assistantSeq, String traceId);

    /**
     * token 帧：增量文本。
     *
     * @param reasoning 该帧是否为推理模型的**思考过程**（思维链）。
     *                  🔴 思维链不是正文：前端应区别渲染（如灰色小字），
     *                  且**不能落进 message.content**。
     *                  7 类事件是冻结契约，思维链不新增第 8 类事件，
     *                  靠这个标记位区分。
     */
    void sendToken(SseEmitter emitter, String text, boolean reasoning);

    /** tool_call 帧 */
    void sendToolCall(SseEmitter emitter, Map<String, Object> data);

    /** tool_result 帧。🔴 调用方必须【先落对方表、再推本帧】 */
    void sendToolResult(SseEmitter emitter, Map<String, Object> data);

    /** reference 帧：知识库引用 */
    void sendReference(SseEmitter emitter, Map<String, Object> data);

    /** done 帧：流正常结束，携带 token 汇总 */
    void sendDone(SseEmitter emitter, Map<String, Object> data);

    /** error 帧 */
    void sendError(SseEmitter emitter, int code, String message);
}
