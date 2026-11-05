package com.minicoze.server.common.constant;

/**
 * {@code agent_trace.trace_source} 取值。
 *
 * <p>为什么要有这个常量类：这两个字面量此前散落在
 * {@code ChatServiceImpl#prepare}（手写 {@code "WEB_UI"}）与
 * {@code ApiChatServiceImpl}（私有常量 {@code "SDK_API"}）两处，
 * 而对外文档 {@code TraceVO.traceSource} 的 Swagger 枚举写的是
 * {@code WEB / API / SUB}——<b>三处三个版本</b>。按文档做数据对账
 * （{@code WHERE trace_source = 'WEB'}）会查出 0 行，是典型的
 * 「文档与实现各说各话」缺陷。
 *
 * <p>做法与 {@link TraceStatus} 一致：{@code VARCHAR + CHECK}，Java 侧不引入枚举类型。
 *
 * @see com.minicoze.server.conversation.vo.TraceVO
 */
public final class TraceSource {

    /** 浏览器主链路（{@code ChatController}）。前端 fetch + ReadableStream 发起 */
    public static final String WEB_UI = "WEB_UI";

    /** 外部 API / SDK 链路（{@code InternalApiChatController}，核心 D 进程内调用） */
    public static final String SDK_API = "SDK_API";

    private TraceSource() {
    }
}