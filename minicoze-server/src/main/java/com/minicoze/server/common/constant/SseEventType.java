package com.minicoze.server.common.constant;

/**
 * SSE 事件类型（7 类，对应 {@code AgentStreamEvent#type}）。
 *
 * <p><b>生成权归属</b>：{@link #START} 由 Java 发 —— conversationId / messageId / seq
 * 必须等落库后��能确定，Python 无法知晓。其余 6 类由 Python 发，Java 只做映射转发。
 */
public final class SseEventType {

    /** 会话与消息 id 就绪，此时前端才能拿到 conversationId 创建消息气泡 */
    public static final String START = "start";
    /** 增量 token。⚠️ 严禁逐 token 落库，只在内存累加 */
    public static final String TOKEN = "token";
    /** 工具调用开始（Python 侧准备调用插件/工作流） */
    public static final String TOOL_CALL = "tool_call";
    /** 工具执行结果。🔴 必须【先落对方表、再推 SSE】，保证前端刷新后看得到 */
    public static final String TOOL_RESULT = "tool_result";
    /** 知识库引用。位于 tool 事件之间，由检索工具产生 */
    public static final String REFERENCE = "reference";
    /** 流式结束，携带 token 汇总与耗时 */
    public static final String DONE = "done";
    /** 出错。同样要先落终态再推 */
    public static final String ERROR = "error";

    private SseEventType() {
    }
}