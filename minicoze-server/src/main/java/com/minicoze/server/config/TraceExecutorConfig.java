package com.minicoze.server.config;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import com.minicoze.server.security.TraceMdcTaskDecorator;

/**
 * 承载 traceId 的专用线程池。
 *
 * <p>为什么必须有这个 Bean：{@link TraceMdcTaskDecorator} 是「死代码」——
 * 它本身不做任何事，只有被 {@code ThreadPoolTaskExecutor#setTaskDecorator} 挂上、
 * 且任务经由本线程池提交时才会生效。没有这个 Bean，
 * SSE 推送与并行工具调用的日志就会丢 traceId。
 *
 * <p>禁止用默认线程池：{@code CompletableFuture.supplyAsync(...)} 走
 * {@code ForkJoinPool.commonPool()}，不经过任何 {@code TaskDecorator}，traceId 必丢。
 *
 * <p>覆盖范围仅限「经本线程池提交的任务」：Reactor 的
 * {@code reactor-http-nio-*} / {@code boundedElastic-*} 不经过这里，
 * 在那里读 traceId 需要自己搬（见 {@code PythonAgentClientServiceImpl#withTrace}）。
 * 别以为挂了 TaskDecorator 就万事大吉——这个误解导致过流式日志全部 {@code [traceId=-]}。
 *
 * <h3>🔴 两个池必须分开（2026-10-29 修掉的真实容量缺陷）</h3>
 *
 * <p>此前只有一个 {@code traceExecutor}，同时承载两类性质完全相反的任务：
 * <ul>
 *   <li><b>长阻塞</b>：{@code streamTo} 整条 SSE 流的生命周期，最长是
 *       {@code PythonAgentClientServiceImpl#run} 里的 {@code done.await(305s)}；</li>
 *   <li><b>短查询</b>：{@code AgentConfigServiceImpl#loadMetaInParallel} 三路工具元数据
 *       （{@code get(500ms)} 硬超时）、核心 A {@code getRuntimeConfig} 三路绑定
 *       （{@code join()}，无超时）。</li>
 * </ul>
 *
 * <p>而当时的配置是 {@code core=4 / max=16 / queueCapacity=256}。{@code ThreadPoolTaskExecutor}
 * 内部就是 {@link ThreadPoolExecutor}，标准语义是「core 满了<b>先入队</b>，队列满了才扩到 max」
 * ——256 的队列让 {@code maxPoolSize} <b>永远不生效</b>。于是
 * <b>4 条并发流就把池占满</b>，第 5 个请求的短查询全部入队等位置，
 * {@code get(500ms)} 集体超时 → 工具与知识库静默降级（{@code extra.degraded} 三路全中）。
 *
 * <p>那不是可观测性问题，是容量问题。修法即本类现在的样子：
 * <ul>
 *   <li>{@code streamExecutor}：专供长阻塞的流式任务，线程数≈最大并发流数、<b>队列为 0</b>
 *       ——排队对 SSE 毫无意义（start 帧已经发出去了，用户干等），饱和时应当立刻拒绝；</li>
 *   <li>{@code traceExecutor}：只留短任务，{@code queueCapacity=0} 让 {@code maxPoolSize}
 *       真正生效，绝不把长阻塞任务提交进来。</li>
 * </ul>
 *
 * <p>⚠️ 核心 A 的 {@code AgentServiceImpl} 也注入 {@code traceExecutor}，它提交的正是
 * 「三路绑定批量查询」这类短任务，与上面的定位一致，无须改动。
 */
@Configuration
@EnableAsync
public class TraceExecutorConfig {

    /** 短任务池 Bean 名：业务代码用 {@code @Qualifier("traceExecutor")} 注入 */
    public static final String EXECUTOR_NAME = "traceExecutor";

    /** 流式长任务池 Bean 名。只允许两个 Chat Controller 使用 */
    public static final String STREAM_EXECUTOR_NAME = "streamExecutor";

    /**
     * 短任务池 core。
     *
     * <p>{@code queueCapacity=0} 是必须的：线程池只在队列满时才把线程数从 core 扩到 max，
     * 给队列等于给 max 判死刑（老配置 256 的队列让 max=16 永远不生效）。
     * 队列为 0 时线程数直接按需涨到 max，再满则 {@code CallerRunsPolicy} 在调用线程执行
     * ——调用线程天然带着 traceId，且形成背压而不是静默丢任务。
     */
    @Value("${minicoze.executor.trace.core-size:8}")
    private int traceCoreSize;

    @Value("${minicoze.executor.trace.max-size:32}")
    private int traceMaxSize;

    /**
     * 流式池线程数。
     *
     * <p>core 与 max 取同一个值：流式并发上限应当是一个<b>明确的容量目标</b>，
     * 不是「先 4 个试试」。写成 core&lt;max 只会让池在饱和前来回创建/销毁线程，
     * 对长阻塞任务毫无收益。
     */
    @Value("${minicoze.executor.stream.size:32}")
    private int streamSize;

    @Bean(name = EXECUTOR_NAME)
    public Executor traceExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(traceCoreSize);
        executor.setMaxPoolSize(traceMaxSize);
        // 🔴 必须 0：非 0 的队列会让 maxPoolSize 变成摆设（见类注释）
        executor.setQueueCapacity(0);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("trace-");
        // 🔑 关键：把 traceId 复制到执行线程，没有这行 SSE 会丢 traceId
        executor.setTaskDecorator(new TraceMdcTaskDecorator());
        // 队列为 0 时 CallerRuns 才是真正的「最后一道闸」：由调用线程执行，天然带 traceId，
        // 且形成背压不静默丢任务
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        return executor;
    }

    /**
     * 流式长任务池：每条 SSE 流独占一个线程，直到该流结束。
     *
     * <p>{@code queueCapacity=0} + {@code AbortPolicy}：饱和时立刻抛
     * {@code RejectedExecutionException}，由 Controller 捕获后<b>先写终态再报 42900</b>
     * ——绝不能默默入队，那样用户会挂着一条已经发出 start 帧却永远不出 token 的连接，
     * 直到 SseEmitter 300s 超时才等到一个含糊的失败。
     *
     * <p>线程名前缀 {@code stream-}：与 {@code trace-} 区分开，{@code jstack} 时能一眼看出
     * 这批线程是长阻塞的流式任务（占满它们是容量到顶，占满 {@code trace-} 才是故障）。
     */
    @Bean(name = STREAM_EXECUTOR_NAME)
    public Executor streamExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(streamSize);
        executor.setMaxPoolSize(streamSize);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("stream-");
        // traceId 同样要搬：streamTo 里的所有日志都打在这个线程上
        executor.setTaskDecorator(new TraceMdcTaskDecorator());
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        // 关停时最多等 30s；更长的流由 SseEmitter 自身超时兜底
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        return executor;
    }
}