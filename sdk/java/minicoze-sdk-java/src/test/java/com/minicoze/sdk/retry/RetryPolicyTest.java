package com.minicoze.sdk.retry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 退避时长的计算。
 *
 * 抖动是 0~100ms 的随机量，断言只能卡区间不能卡定值；
 * 但「首次尝试不等待」「指数递增」「关掉重试后固定 1 次」这三条必须是确定的。
 */
class RetryPolicyTest {

    @Test
    void firstAttemptNeverWaits() {
        RetryPolicy policy = RetryPolicy.of(3, 300);

        assertEquals(0L, policy.delayMsBeforeAttempt(1), "第一次尝试前不该 sleep");
        assertEquals(0L, policy.delayMsBeforeAttempt(0), "非法序号也返回 0，不能算出负延迟");
    }

    @Test
    void delayGrowsExponentiallyWithJitter() {
        RetryPolicy policy = RetryPolicy.of(4, 300);

        // 第二次失败后等 300ms 基数，第三次 600，第四次 1200，各加 0~100ms 抖动
        assertBetween(300, 400, policy.delayMsBeforeAttempt(2));
        assertBetween(600, 700, policy.delayMsBeforeAttempt(3));
        assertBetween(1200, 1300, policy.delayMsBeforeAttempt(4));
    }

    @Test
    void disabledPolicyStopsAfterOneAttempt() {
        RetryPolicy policy = RetryPolicy.disabled();

        assertFalse(policy.enabled());
        assertEquals(1, policy.maxAttempts(), "关掉重试时最多只尝试一次");
    }

    @Test
    void defaultsMatchDocumentedValues() {
        RetryPolicy policy = RetryPolicy.defaults();

        assertTrue(policy.enabled());
        assertEquals(3, policy.maxAttempts());
    }

    @Test
    void zeroBaseDelayMeansNoWaiting() {
        RetryPolicy policy = RetryPolicy.of(3, 0);

        assertEquals(0L, policy.delayMsBeforeAttempt(2));
        assertEquals(0L, policy.delayMsBeforeAttempt(3));
    }

    private void assertBetween(long minInclusive, long maxInclusive, long actual) {
        assertTrue(actual >= minInclusive && actual <= maxInclusive,
                "期望落在 [" + minInclusive + ", " + maxInclusive + "]，实际 " + actual);
    }
}
