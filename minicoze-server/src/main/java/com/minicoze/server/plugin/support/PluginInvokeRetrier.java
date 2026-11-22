package com.minicoze.server.plugin.support;

import java.util.function.Supplier;

import org.springframework.web.client.ResourceAccessException;

/**
 * 插件调用的重试策略。
 *
 * 为什么要重试：Java 到 Python 的调用是内网 HTTP，抖动（连接被重置、读超时、
 * 容器重启瞬间）会直接把一次「本来会成功」的工具调用记成 failed，而这类失败
 * 用户看到的只是「插件调用失败」，没有任何可干预的余地。工具本身是幂等的
 * （天气/搜索/计算/HTTP 查询），重试一次收益远大于风险。
 *
 * 为什么只重试 ResourceAccessException：它代表传输层失败（连不上、超时、连接重置），
 * 这类才可能下次成功。业务失败（HTTP 200 + success=false）与 4xx 参数错误重试
 * 只会放大错误，必须原样抛出。
 *
 * 为什么退避而不是立刻重试：马上重试大概率还是撞在同一个瞬时故障上
 * （对端刚重启、网络正在抖），隔几百毫秒能显著提高成功率。
 */
public final class PluginInvokeRetrier {

    /** 重试回调：调用方用它打日志，避免这里依赖具体日志实现 */
    @FunctionalInterface
    public interface RetryListener {
        /**
         * @param attempt  即将重试的序号（第 1 次失败时为 1）
         * @param attempts 总尝试次数上限
         * @param cause    触发重试的异常
         * @param sleepMs  本次退避毫秒数
         */
        void onRetry(int attempt, int attempts, RuntimeException cause, long sleepMs);
    }

    private PluginInvokeRetrier() {
    }

    /**
     * 执行一次带重试的调用。
     *
     * @param call         真正的调用（每次重试都会重新执行）
     * @param maxAttempts  总尝试次数，小于 1 时按 1 处理，等于 1 表示不重试
     * @param baseBackoffMs 退避基数，第 n 次重试等待 n 倍基数
     * @param listener     可为 null
     * @return 首次成功的返回值
     * @throws RuntimeException 全部尝试失败时抛出最后一次异常
     */
    public static <T> T execute(Supplier<T> call, int maxAttempts, long baseBackoffMs, RetryListener listener) {
        int attempts = Math.max(maxAttempts, 1);
        RuntimeException lastError = null;

        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                return call.get();
            } catch (ResourceAccessException e) {
                lastError = e;
                if (attempt >= attempts) {
                    break;
                }
                long sleepMs = Math.max(baseBackoffMs, 0) * attempt;
                if (listener != null) {
                    listener.onRetry(attempt, attempts, e, sleepMs);
                }
                sleepQuietly(sleepMs);
            }
        }

        // lastError 必然非空：能走到这里说明所有尝试都抛了 ResourceAccessException
        throw lastError;
    }

    /**
     * 判断某个异常是否属于「值得再试一次」的传输层失败。
     *
     * 对外暴露是为了让调用方在失败落库时能区分「重试过仍失败」与「业务失败」。
     */
    public static boolean isRetryable(Throwable error) {
        return error instanceof ResourceAccessException;
    }

    private static void sleepQuietly(long sleepMs) {
        if (sleepMs <= 0) {
            return;
        }
        try {
            Thread.sleep(sleepMs);
        } catch (InterruptedException interrupted) {
            // 被中断说明有人在要求停止（容器下线），恢复中断标记并放弃重试，
            // 不能吞掉这个标记，否则上层永远感知不到停机
            Thread.currentThread().interrupt();
            throw new IllegalStateException("插件调用重试等待被中断", interrupted);
        }
    }
}
