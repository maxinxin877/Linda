package com.minicoze.server.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 线程池容量测试（2026-10-29）。
 *
 * <p>防的是一个<b>纯容量</b>缺陷，而不是代码写错了：
 * {@code ThreadPoolTaskExecutor} 内部就是 {@link ThreadPoolExecutor}，
 * 标准语义是「core 满了<b>先入队</b>，队列满了才扩到 max」。
 * 老配置 {@code core=4 / max=16 / queueCapacity=256} 里，
 * {@code maxPoolSize=16} <b>永远不会生效</b>——前 256 个任务排完之前不会建第 5 个线程。
 *
 * <h3>🔴 为什么这个测试必须用「真线程池 + 真阻塞任务」</h3>
 *
 * <p>上一轮踩过四次假绿的教训里，第一条就是「边界对齐在规整序列里不触发」，
 * 第二条是「{@code Mono.just()} 同步发射」。这里同理：
 * <ul>
 *   <li>如果任务直接 {@code sleep}，测的是「睡眠够不够久」，不是容量；</li>
 *   <li>如果用 {@code Runnable::run} 之类的直接执行器，<b>线程池根本没被经过</b>
 *       ——{@code threeRoutesShareOneTimeoutBudget} 就是这么绿着的，
 *       它完全证明不了 {@code traceExecutor} 的容量。</li>
 * </ul>
 *
 * <p>所以这里必须：真 {@link ThreadPoolExecutor} + {@link CountDownLatch} 卡住线程，
 * 然后直接读 {@code getPoolSize()} 看线程有没有真的涨起来。
 * 队列非 0 时，第 core+1 个任务会安静地躺进队列，线程数停在 core——断言就会红。
 *
 * <h3>反向验证方式（改完必须跑一遍）</h3>
 *
 * <p>把 {@code setQueueCapacity(0)} 改回 256 再跑本类：
 * {@code tracePoolGrowsBeyondCore} 与 {@code streamPoolRejectsWhenSaturated}
 * 都应立刻变红。若仍绿，说明测试没打到点上，得重写。
 */
class TraceExecutorConfigTest {

    /** 拿到底层 JDK 线程池，断言它的真实参数 */
    private static ThreadPoolExecutor jdk(Executor executor) {
        return ((ThreadPoolTaskExecutor) executor).getThreadPoolExecutor();
    }

    /**
     * 造一个「已注入配置」的 Config。
     *
     * <p>三个字段都是 {@code @Value} 注入的，直接 {@code new} 出来是 0，
     * 而 code=0 的池 {@code ThreadPoolTaskExecutor} 会退化成默认值，
     * 断言「core 与 max 相等」之类就会失去意义。这里按生产默认值显式填充。
     */
    private static TraceExecutorConfig configWithDefaults() {
        // 注意不能写 configWithDefaults()——批量替换会把它改成自调用（无限递归）
        TraceExecutorConfig config = new TraceExecutorConfig();
        setField(config, "traceCoreSize", 8);
        setField(config, "traceMaxSize", 32);
        setField(config, "streamSize", 32);
        return config;
    }

    private static void setField(Object target, String name, int value) {
        try {
            java.lang.reflect.Field f = TraceExecutorConfig.class.getDeclaredField(name);
            f.setAccessible(true);
            f.setInt(target, value);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("注入测试配置失败：" + name, ex);
        }
    }

    /** 等在 latch 上，超时返回 false（不抛，方便断言时给自定义消息） */
    private static boolean await(CountDownLatch latch, long seconds) {
        try {
            return latch.await(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Test
    @DisplayName("🔴 两个池必须是不同实例（合成一个池 = 长阻塞流把短查询挤到降级）")
    void poolsAreSeparate() {
        TraceExecutorConfig config = configWithDefaults();

        Executor trace = config.traceExecutor();
        Executor stream = config.streamExecutor();
        try {
            assertNotSame(trace, stream,
                    "traceExecutor 与 streamExecutor 是同一个实例："
                            + "流式任务又和短查询挤在一起了");
        } finally {
            ((ThreadPoolTaskExecutor) trace).shutdown();
            ((ThreadPoolTaskExecutor) stream).shutdown();
        }
    }

    @Test
    @DisplayName("🔴 traceExecutor 的队列必须为 0，否则 maxPoolSize 是摆设")
    void tracePoolQueueIsZeroSoMaxTakesEffect() {
        TraceExecutorConfig config = configWithDefaults();

        Executor trace = config.traceExecutor();
        try {
            ThreadPoolExecutor tpe = jdk(trace);
            assertEquals(0, tpe.getQueue().remainingCapacity(),
                    "队列容量为 0 才符合「先扩线程、再谈排队」；"
                            + "非 0 队列会让 maxPoolSize 永远不生效（老配置 256 的坑）");
        } finally {
            ((ThreadPoolTaskExecutor) trace).shutdown();
        }
    }

    @Test
    @DisplayName("🔴 短任务池要能真的涨过 core（队列非 0 时这里会停在 core）")
    void tracePoolGrowsBeyondCore() {
        TraceExecutorConfig config = configWithDefaults();
        Executor trace = config.traceExecutor();
        ThreadPoolExecutor tpe = jdk(trace);

        int core = tpe.getCorePoolSize();
        int target = core + 1;   // 只多要一个线程：刚好跨过 core 边界

        CountDownLatch started = new CountDownLatch(target);
        CountDownLatch release = new CountDownLatch(1);
        try {
            for (int i = 0; i < target; i++) {
                trace.execute(() -> {
                    started.countDown();
                    // 真阻塞：线程被占住不放，池才必须扩容
                    await(release, 10);
                });
            }

            // 🔴 这条断言就是缺陷本身：queueCapacity>0 时第 core+1 个任务进队列，
            //    永远不 start → await 超时 → 返回 false
            assertTrue(await(started, 3),
                    "提交了 " + target + " 个阻塞任务，但只有 " + (target - 1)
                            + " 个跑起来——多出来的那个进了队列而不是新开线程，"
                            + "说明 maxPoolSize 不生效（queueCapacity 必须为 0）");
            assertEquals(target, tpe.getPoolSize(),
                    "线程数应涨到 " + target + "；停在 " + core
                            + " 说明扩容被队列拦住了");
        } finally {
            release.countDown();
            ((ThreadPoolTaskExecutor) trace).shutdown();
        }
    }

    @Test
    @DisplayName("🔴 流式池饱和必须立刻拒绝，不能排队（排队 = 用户干等 300s）")
    void streamPoolRejectsWhenSaturated() {
        TraceExecutorConfig config = configWithDefaults();
        Executor stream = config.streamExecutor();
        ThreadPoolExecutor tpe = jdk(stream);

        int size = tpe.getCorePoolSize();
        CountDownLatch started = new CountDownLatch(size);
        CountDownLatch release = new CountDownLatch(1);
        try {
            // 先把所有线程占满
            for (int i = 0; i < size; i++) {
                stream.execute(() -> {
                    started.countDown();
                    await(release, 10);
                });
            }
            assertTrue(await(started, 3),
                    "只跑起来 " + started.getCount() + " 个占位任务，流式池容量与预期不符");

            // 再来一条：队列为 0 + AbortPolicy → 必须抛，而不是默默排队
            assertThrows(TaskRejectedException.class,
                    () -> stream.execute(() -> { }),
                    "流式池满了却没拒绝：这条流会挂着一条已发 start 帧的连接干等超时");
        } finally {
            release.countDown();
            ((ThreadPoolTaskExecutor) stream).shutdown();
        }
    }

    @Test
    @DisplayName("流式池 core 与 max 相等（不玩「先 4 个试试」）")
    void streamPoolCoreEqualsMax() {
        TraceExecutorConfig config = configWithDefaults();

        Executor stream = config.streamExecutor();
        try {
            ThreadPoolExecutor tpe = jdk(stream);
            assertEquals(tpe.getCorePoolSize(), tpe.getMaximumPoolSize(),
                    "流式并发上限应是明确的容量目标，core<max 只会让长任务来回创建线程");
        } finally {
            ((ThreadPoolTaskExecutor) stream).shutdown();
        }
    }
}