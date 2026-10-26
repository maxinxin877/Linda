package com.minicoze.server.conversation.controller;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 一条 SSE 流的「终态写入权」。
 *
 * <p>一次流式对话有 5 条路径可能写终态，而终态只能写一次：{@code done}/{@code error} 帧、
 * 流线程异常、{@code onError}（客户端断开）、{@code onTimeout}（300s）。
 * 没有抢占会出现两类故障：<b>后写覆盖先写</b>（用户已断开，流线程补写 SUCCEEDED）、
 * <b>漏写</b>（回调写了 message 就中断，trace 永久停在 RUNNING）。
 *
 * <p>用 CAS 而非 synchronized：这几条路径跨线程（servlet 异步回调线程 vs
 * {@code traceExecutor} 线程），CAS 无锁、也不会持锁调数据库。
 *
 * <p><b>绝不能注册成 Spring Bean</b>：它是每条流一份的状态，不是单例。
 * 做成单例会让所有并发对话共用一个标志位——第一个 claim 成功后其余全部写不进终态。
 */
final class StreamOutcome {

    private final AtomicBoolean claimed = new AtomicBoolean(false);

    /**
     * 尝试取得终态写入权。
     *
     * @return {@code true} = 本次是第一个，调用方<b>必须</b>写终态；
     *         {@code false} = 已被别的路径抢先，调用方<b>不能</b>再写
     */
    boolean claim() {
        return claimed.compareAndSet(false, true);
    }
}