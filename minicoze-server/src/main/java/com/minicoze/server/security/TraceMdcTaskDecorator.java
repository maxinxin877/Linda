package com.minicoze.server.security;

import java.util.Map;

import org.slf4j.MDC;
import org.springframework.core.task.TaskDecorator;

/**
 * 线程池任务装饰器：把提交线程的 traceId 复制到执行线程。
 *
 * <p><b>为什么必须有</b>：MDC 基于 ThreadLocal，线程池会复用线程且<b>不自动传递</b>。
 * SSE 流式推送、并行工具调用都发生在 {@code traceExecutor} 里，
 * 不装这个装饰器就会出现「主线程日志有 traceId、异步线程日志没有」的断链，
 * 而这恰好是核心 E 的主场景。
 *
 * <p><b>⚠️ 必须配合 {@code TraceExecutorConfig#traceExecutor} 使用</b>：
 * 只有用那个 Bean 提交任务才生效。直接写
 * {@code CompletableFuture.supplyAsync(...)}（用 ForkJoinPool.commonPool）
 * <b>依然会丢 traceId</b>，排查时别被误导。
 *
 * <p><b>finally 里清理</b>：线程会被复用，不清理会污染下一个任务的 MDC。
 */
public class TraceMdcTaskDecorator implements TaskDecorator {

    @Override
    public Runnable decorate(Runnable runnable) {
        // 在<b>提交线程</b>里先取出快照 —— 这段代码运行在提交时，不是执行时
        Map<String, String> context = MDC.getCopyOfContextMap();
        String traceId = TraceIdContext.get();

        return () -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            try {
                if (context != null) {
                    MDC.setContextMap(context);
                } else {
                    MDC.clear();
                }
                // ThreadLocal 也要显式搬：业务代码可能读 TraceIdContext.get() 而不只读 MDC
                if (traceId != null) {
                    TraceIdContext.bind(traceId);
                } else {
                    TraceIdContext.clear();
                }
                runnable.run();
            } finally {
                // 还原为执行线程原有上下文，避免污染后续复用同一线程的任务
                if (previous != null) {
                    MDC.setContextMap(previous);
                } else {
                    MDC.clear();
                }
                TraceIdContext.clear();
            }
        };
    }
}