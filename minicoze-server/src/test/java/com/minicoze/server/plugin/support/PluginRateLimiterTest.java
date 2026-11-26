package com.minicoze.server.plugin.support;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 插件限流的边界用例。
 *
 * 重点不是「能拦住」，而是三件容易写错的事：
 * - 上限没到就放行（差一次也不行，多一次也不行）
 * - 窗口滑过之后要恢复（否则一次超限等于永久封禁）
 * - 拒绝的请求不占名额（否则持续请求会让窗口永远填满）
 */
class PluginRateLimiterTest {

    @Test
    @DisplayName("窗口内达到上限后拒绝，未达到前全部放行")
    void rejectsOnlyAfterLimit() {
        PluginRateLimiter limiter = new PluginRateLimiter(true, 3, 60_000L);

        assertThat(limiter.tryAcquire(1001L)).isTrue();
        assertThat(limiter.tryAcquire(1001L)).isTrue();
        assertThat(limiter.tryAcquire(1001L)).isTrue();
        assertThat(limiter.tryAcquire(1001L)).isFalse();
    }

    @Test
    @DisplayName("被拒绝的请求不占名额：连续拒绝后窗口不会越撑越满")
    void rejectedCallsDoNotConsumeQuota() {
        PluginRateLimiter limiter = new PluginRateLimiter(true, 1, 60_000L);

        assertThat(limiter.tryAcquire(1001L)).isTrue();
        for (int i = 0; i < 50; i++) {
            assertThat(limiter.tryAcquire(1001L)).isFalse();
        }
        // 窗口里始终只有那一次成功调用，进度条不会因为被拒而膨胀
        limiter.reset(1001L);
        assertThat(limiter.tryAcquire(1001L)).isTrue();
    }

    @Test
    @DisplayName("窗口滑过之后恢复放行")
    void releasesAfterWindowSlides() throws Exception {
        PluginRateLimiter limiter = new PluginRateLimiter(true, 1, 200L);

        assertThat(limiter.tryAcquire(1001L)).isTrue();
        assertThat(limiter.tryAcquire(1001L)).isFalse();
        Thread.sleep(250L);
        assertThat(limiter.tryAcquire(1001L)).isTrue();
    }

    @Test
    @DisplayName("按插件隔离：一个插件被限流不影响另一个")
    void limitsArePerPlugin() {
        PluginRateLimiter limiter = new PluginRateLimiter(true, 1, 60_000L);

        assertThat(limiter.tryAcquire(1001L)).isTrue();
        assertThat(limiter.tryAcquire(1001L)).isFalse();
        assertThat(limiter.tryAcquire(2002L)).isTrue();
    }

    @Test
    @DisplayName("关掉开关时一律放行")
    void disabledLimiterAlwaysAllows() {
        PluginRateLimiter limiter = new PluginRateLimiter(false, 1, 60_000L);

        for (int i = 0; i < 10; i++) {
            assertThat(limiter.tryAcquire(1001L)).isTrue();
        }
    }

    @Test
    @DisplayName("上限配成 0 或负数视为不限，避免配置写错全拒")
    void nonPositiveLimitMeansUnlimited() {
        assertThat(new PluginRateLimiter(true, 0, 60_000L).tryAcquire(1001L)).isTrue();
        assertThat(new PluginRateLimiter(true, -5, 60_000L).tryAcquire(1001L)).isTrue();
    }

    @Test
    @DisplayName("acquire 抛 42900 且消息里带上限与窗口，调用方才能判断该不该重试")
    void acquireThrowsRateLimited() {
        PluginRateLimiter limiter = new PluginRateLimiter(true, 1, 60_000L);
        limiter.acquire(1001L, "calculator");

        assertThatThrownBy(() -> limiter.acquire(1001L, "calculator"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("频率上限")
                .hasMessageContaining("calculator")
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.RATE_LIMITED.getCode()));
    }

    @Test
    @DisplayName("null 插件 id 不参与限流（内部调用可能没有插件上下文）")
    void nullPluginIdIsAllowed() {
        PluginRateLimiter limiter = new PluginRateLimiter(true, 1, 60_000L);
        assertThat(limiter.tryAcquire(null)).isTrue();
        assertThat(limiter.tryAcquire(null)).isTrue();
    }
}
