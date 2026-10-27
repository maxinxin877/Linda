package com.minicoze.server.config;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import com.minicoze.server.security.TraceMdcTaskDecorator;

/**
 * 承载 traceId 的专用线程池。
 *
 * <p><b>为什么必须有这个 Bean</b>：{@link TraceMdcTaskDecorator} 是「死代码」——
 * 它本身不做任何事，只有被 {@code ThreadPoolTaskExecutor#setTaskDecorator} 挂上、
 * 且任务<b>经由本线程池提交</b>时才会生效。没有这个 Bean，
 * SSE 推送与并行工具调用的日志就会丢 traceId。
 *
 * <p><b>⚠️ 禁止用默认线程池</b>：{@code CompletableFuture.supplyAsync(...)} 走
 * {@code ForkJoinPool.commonPool()}，不经过任何 {@code TaskDecorator}，traceId 必丢。
 * 需要并发时请注入本 Bean（注入名 {@code traceExecutor}）。
 *
 * <p><b>⚠️ 覆盖范围仅限「经本线程池提交的任务」</b>：Reactor 的
 * {@code reactor-http-nio-*} / {@code boundedElastic-*} 不经过这里，
 * 在那里读 traceId 需要自己搬（见 {@code PythonAgentClientServiceImpl#withTrace}）。
 * 别以为挂了 TaskDecorator 就万事大吉——这个误解导致过流式日志全部 {@code [traceId=-]}。
 *
 * <p><b>参数取舍</b>：core 4 / max 16 / queue 256，线程名固定前缀 {@code trace-}——
 * 线程名带前缀是排查时 {@code jstack} 能一眼认出这批线程的关键。
 */
@Configuration
@EnableAsync
public class TraceExecutorConfig {

    /** Bean 名：业务代码用 {@code @Qualifier("traceExecutor")} 注入 */
    public static final String EXECUTOR_NAME = "traceExecutor";

    @Bean(name = EXECUTOR_NAME)
    public Executor traceExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(256);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("trace-");
        // 🔑 关键：把 traceId 复制到执行线程，没有这行 SSE 会丢 traceId。
        // 拒绝策略 CallerRuns：队列满时由调用线程执行，天然带着 traceId，且形成背压不静默丢任务
        executor.setTaskDecorator(new TraceMdcTaskDecorator());
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        return executor;
    }
}