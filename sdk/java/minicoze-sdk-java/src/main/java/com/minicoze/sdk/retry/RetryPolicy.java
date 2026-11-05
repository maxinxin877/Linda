package com.minicoze.sdk.retry;

/**
 * 重试策略：指数退避 + 抖动，可整体关闭（架构文档要求「可关闭」）。
 *
 * <p>默认 3 次（共最多 3 次尝试）、基数 300ms：
 * 300ms → 600ms → 1200ms，各加 0~100ms 随机抖动。
 *
 * <p>⚠️ <b>只对「可重试错误」生效</b>：连接失败、429、5xx。
 * 401 / 400 / 业务码错误永远不重试。
 */
public final class RetryPolicy {

    private static final RetryPolicy DISABLED = new RetryPolicy(1, 0, false);
    private static final RetryPolicy DEFAULTS = new RetryPolicy(3, 300, true);

    private final int maxAttempts;
    private final long baseDelayMs;
    private final boolean enabled;

    private RetryPolicy(int maxAttempts, long baseDelayMs, boolean enabled) {
        this.maxAttempts = maxAttempts;
        this.baseDelayMs = baseDelayMs;
        this.enabled = enabled;
    }

    public static RetryPolicy defaults() {
        return DEFAULTS;
    }

    /** 关掉重试：maxAttempts 固定为 1 */
    public static RetryPolicy disabled() {
        return DISABLED;
    }

    public static RetryPolicy of(int maxAttempts, long baseDelayMs) {
        return new RetryPolicy(Math.max(1, maxAttempts), Math.max(0, baseDelayMs), true);
    }

    public boolean enabled() {
        return enabled;
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    /**
     * 第 attempt 次失败后要等多久（attempt 从 1 开始）。
     * 抖动是为了避免大量客户端在同一时刻齐步重试，把服务端二次打崩。
     */
    public long delayMsBeforeAttempt(int attempt) {
        if (attempt <= 1 || baseDelayMs == 0) {
            return 0L;
        }
        long exp = baseDelayMs << (attempt - 2);
        return exp + (long) (Math.random() * 100);
    }
}
