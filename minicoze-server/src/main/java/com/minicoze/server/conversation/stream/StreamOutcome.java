package com.minicoze.server.conversation.stream;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 一条 SSE 流的「终态写入权」。
 *
 * 一次流式对话有 5 条路径可能写终态，而终态只能写一次：{@code done}/{@code error} 帧、
 * 流线程异常、{@code onError}（客户端断开）、{@code onTimeout}（300s）。
 * 没有抢占会出现两类故障：后写覆盖先写（用户已断开，流线程补写 SUCCEEDED）、
 * 漏写（回调写了 message 就中断，trace 永久停在 RUNNING）。
 *
 * 用 CAS 而非 synchronized：这几条路径跨线程（servlet 异步回调线程 vs
 * {@code traceExecutor} 线程），CAS 无锁、也不会持锁调数据库。
 *
 * 绝不能注册成 Spring Bean：它是每条流一份的状态，不是单例。
 * 做成单例会让所有并发对话共用一个标志位——第一个 claim 成功后其余全部写不进终态。
 */
final class StreamOutcome {

    private final AtomicBoolean claimed = new AtomicBoolean(false);

    /**
     * 流线程已产出的正文快照，供回调线程在超时/关闭时抢救。
     *
     * 为什么放这里：正文聚合缓冲是流线程的局部变量，只有流线程拿得到。
     * 而 {@code onTimeout} / {@code onCompletion} 跑在 servlet 异步回调线程上——
     * 此前它们写终态时只能传空串，于是一条已经生成几千字、最后超时的回答被落成
     * 空内容，用户刷新后内容凭空消失。
     *
     * 由流线程在每次追加后更新；回调线程读到的是「至少到这里为止」的内容，
     * 差一点可接受（总比全丢强）。
     */
    private final AtomicReference<String> partialText = new AtomicReference<>("");

    /** 流线程调用：更新已产出正文快照 */
    void updatePartialText(String text) {
        partialText.set(text);
    }

    /** 回调线程调用：取当前已产出正文（可能为空串） */
    String partialText() {
        return partialText.get();
    }

    /**
     * 尝试取得终态写入权。
     *
     * @return {@code true} = 本次是第一个，调用方必须写终态；
     *         {@code false} = 已被别的路径抢先，调用方不能再写
     */
    boolean claim() {
        return claimed.compareAndSet(false, true);
    }
}
