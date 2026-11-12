package com.minicoze.server.conversation.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link StreamOutcome} 抢占语义测试。
 *
 * 它守的是一个真实故障：一次流式对话有 5 条路径可能写终态
 * （done / error 帧 / 流异常 / onError / onTimeout），没有抢占权时会出现
 * 「后写覆盖先写」与「漏写」。这里直接验证：并发抢，只能有一个赢。
 */
class StreamOutcomeTest {

    @Test
    @DisplayName("claim 只能成功一次：第二次起全部返回 false")
    void claimOnlyOnce() {
        StreamOutcome outcome = new StreamOutcome();

        assertTrue(outcome.claim(), "第一次 claim 必须成功，否则没人写终态");
        assertFalse(outcome.claim(), "第二次 claim 必须失败，否则会覆盖已有终态");
        assertFalse(outcome.claim(), "之后任意次都应失败");
    }

    @Test
    @DisplayName("多线程并发抢：恰好一个赢家，其余全输")
    void claimUnderConcurrency() throws Exception {
        // 200 个线程抢同一个 outcome，模拟「流线程收到 done」与「回调线程 onError」
        // 几乎同时到达的竞态。用 CAS 的话赢家必须恰好 1 个——多于 1 就是终态被写两次。
        int threads = 200;
        StreamOutcome outcome = new StreamOutcome();
        AtomicInteger winners = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);

        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            for (int i = 0; i < threads; i++) {
                pool.execute(() -> {
                    try {
                        start.await();
                        if (outcome.claim()) {
                            winners.incrementAndGet();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }

            start.countDown();   // 同时放行，最大化碰撞概率
            assertTrue(done.await(10, TimeUnit.SECONDS), "并发 claim 未在 10s 内完成");
        } finally {
            pool.shutdownNow();
        }

        assertTrue(winners.get() == 1,
                "赢家必须恰好 1 个，实际 " + winners.get() + " 个——终态被重复写入");
    }

    @Test
    @DisplayName("每条流各持一个实例：互不干扰")
    void instancesAreIndependent() {
        // 这个用例守的是「StreamOutcome 绝不能做成 Spring 单例」这条约束。
        // 若哪天有人给它加 @Component，两条并发对话会共用一个标志位，
        // 第二条对话永远写不进终态（trace 永久 RUNNING）。
        StreamOutcome first = new StreamOutcome();
        StreamOutcome second = new StreamOutcome();

        assertTrue(first.claim(), "第一条流抢占成功");
        assertTrue(second.claim(), "第二条流必须也能抢占成功——两条流是独立的");
    }

    @Test
    @DisplayName("正文快照：默认空串，写入后可读")
    void partialTextSnapshot() {
        // 守的是「超时/关闭回调能抢救已产出正文」这条修复：
        // 此前回调线程只能传空串，一条生成几千字后超时的回答被落成空内容。
        StreamOutcome outcome = new StreamOutcome();

        assertEquals("", outcome.partialText(), "默认必须是空串而不是 null——调用方会直接落库");

        outcome.updatePartialText("已经生成的半段回答");
        assertEquals("已经生成的半段回答", outcome.partialText());
    }

    @Test
    @DisplayName("正文快照：回调线程能读到流线程写的最新值")
    void partialTextVisibleAcrossThreads() throws Exception {
        // 真实场景：流线程持续 append，onTimeout 在 servlet 异步回调线程上读。
        // 用 AtomicReference 保证可见性，这里验证跨线程确实读得到最新值。
        StreamOutcome outcome = new StreamOutcome();
        CountDownLatch written = new CountDownLatch(1);

        Thread streamThread = new Thread(() -> {
            outcome.updatePartialText("跨线程写入的正文");
            written.countDown();
        });
        streamThread.start();

        assertTrue(written.await(10, TimeUnit.SECONDS), "流线程未在 10s 内完成写入");
        streamThread.join();

        assertEquals("跨线程写入的正文", outcome.partialText(), "回调线程必须能读到流线程写入的快照");
    }
}
