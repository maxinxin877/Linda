package com.minicoze.server.openapi.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * QPS 滑动窗口的边界行为。
 *
 * 限流器是纯内存实现（{@code ConcurrentHashMap + Deque}），不依赖数据库，
 * 所以这里直接 new 出来测，第二个参数传 null 即可：
 * QPS 分支不碰 ApiCallLogWriter，只有日配额才会用到它。
 */
class ApiKeyRateLimiterTest {

    private static final long WINDOW_MS = 1000L;

    private final ApiKeyRateLimiter limiter = new ApiKeyRateLimiter(null);

    @Test
    void rejectsRequestBeyondLimitInsideWindow() {
        assertTrue(limiter.tryAcquireQps(1L, 2), "第 1 次应放行");
        assertTrue(limiter.tryAcquireQps(1L, 2), "第 2 次应放行");
        assertFalse(limiter.tryAcquireQps(1L, 2), "第 3 次应被拒，这才是限流生效");
    }

    @Test
    void recoversAfterWindowSlides() throws InterruptedException {
        assertTrue(limiter.tryAcquireQps(2L, 1));
        assertFalse(limiter.tryAcquireQps(2L, 1), "窗口内第二次必须被拒");

        // 窗口是 1 秒，多等 100ms 抵消调度误差
        Thread.sleep(WINDOW_MS + 100);

        assertTrue(limiter.tryAcquireQps(2L, 1), "窗口滚动后应恢复");
    }

    @Test
    void nullOrZeroLimitMeansUnlimited() {
        assertTrue(limiter.tryAcquireQps(3L, null), "qpsLimit 为 null 视为不限");
        assertTrue(limiter.tryAcquireQps(3L, 0), "0 视为不限，不能当 0 次配额全拒");
        assertTrue(limiter.tryAcquireQps(null, 1), "没有 keyId 时不限流");
    }

    @Test
    void differentKeysUseIndependentWindows() {
        assertTrue(limiter.tryAcquireQps(4L, 1));
        assertFalse(limiter.tryAcquireQps(4L, 1));

        // 换一把 Key 不应受前一把影响
        assertTrue(limiter.tryAcquireQps(5L, 1));
    }
}
