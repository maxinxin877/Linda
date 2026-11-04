package com.minicoze.server.security;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.config.LoginRateLimitProperties;

/**
 * {@link LoginRateLimiter} 的行为测试（审查报告 P3 4.5）。
 *
 * <p>钉住三件最容易写错的事：
 * <ol>
 *   <li>计数维度是 <b>IP 与账号取与</b> —— 只按账号会误伤受害者，只按 IP 能换代理绕过；</li>
 *   <li>账号必须归一化后作 key，否则大小写变体各得一份额度，等于把上限翻倍；</li>
 *   <li>超限抛的是 42900（对应 HTTP 429），不能兜底成 50000。</li>
 * </ol>
 */
class LoginRateLimiterTest {

    private static final String ACCOUNT = "tester@example.com";

    /** 造限流器：maxAttempts 默认 10，测试里多写几条覆盖不同策略 */
    private static LoginRateLimiter limiter(int maxAttempts, long windowSeconds, boolean enabled) {
        LoginRateLimitProperties props = new LoginRateLimitProperties();
        props.setMaxAttempts(maxAttempts);
        props.setWindowSeconds(windowSeconds);
        props.setEnabled(enabled);
        return new LoginRateLimiter(props);
    }

    private static MockHttpServletRequest requestFrom(String realIp) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/login");
        request.addHeader("X-Real-IP", realIp);
        return request;
    }

    @Test
    @DisplayName("前 maxAttempts 次放行，第 maxAttempts+1 次拒绝且错误码是 42900")
    void allowsUpToMaxAttemptsThenRejects() {
        LoginRateLimiter limiter = limiter(3, 300, true);
        MockHttpServletRequest request = requestFrom("10.0.0.1");

        for (int i = 0; i < 3; i++) {
            assertDoesNotThrow(() -> limiter.consumeOrThrow(request, ACCOUNT));
        }

        var ex = assertThrows(BusinessException.class,
                () -> limiter.consumeOrThrow(request, ACCOUNT));
        assertEquals(ErrorCode.RATE_LIMITED.getCode(), ex.getCode(),
                "必须是 42900（HTTP 429）；若兜底成 50000 说明 GlobalExceptionHandler 没接住");
        assertEquals(429, ErrorCode.RATE_LIMITED.getHttpStatus());
    }

    @Test
    @DisplayName("🔴 同一账号换 IP 不叠加：按 IP 单维度限流会被代理池绕过，取与才有这层隔离")
    void differentIpsGetSeparateQuotas() {
        LoginRateLimiter limiter = limiter(2, 300, true);

        assertDoesNotThrow(() -> limiter.consumeOrThrow(requestFrom("10.0.0.1"), ACCOUNT));
        assertDoesNotThrow(() -> limiter.consumeOrThrow(requestFrom("10.0.0.2"), ACCOUNT));
        assertEquals(1, limiter.currentAttempts(requestFrom("10.0.0.2"), ACCOUNT));
    }

    @Test
    @DisplayName("🔴 同一 IP 换账号不互相拖累：只按 IP 计会让攻击者把同出口的正常用户一起锁死")
    void differentAccountsGetSeparateQuotas() {
        LoginRateLimiter limiter = limiter(1, 300, true);

        assertDoesNotThrow(() -> limiter.consumeOrThrow(requestFrom("10.0.0.1"), "a@example.com"));
        assertDoesNotThrow(() -> limiter.consumeOrThrow(requestFrom("10.0.0.1"), "b@example.com"));
        assertThrows(BusinessException.class,
                () -> limiter.consumeOrThrow(requestFrom("10.0.0.1"), "a@example.com"));
    }

    @Test
    @DisplayName("账号大小写与首尾空格归一后共用一份额度")
    void normalizesAccountBeforeKeying() {
        LoginRateLimiter limiter = limiter(2, 300, true);
        MockHttpServletRequest request = requestFrom("10.0.0.9");

        limiter.consumeOrThrow(request, "User@Example.COM");
        limiter.consumeOrThrow(request, "  user@example.com  ");

        // 断言读归一后的字面量：两次写入必须落在同一个桶里
        assertEquals(2, limiter.currentAttempts(request, "user@example.com"),
                "不归一的话这两个写法各得一份额度，等于把上限翻倍");
        assertThrows(BusinessException.class,
                () -> limiter.consumeOrThrow(request, "USER@EXAMPLE.COM"));
    }

    @Test
    @DisplayName("登录成功后清零，历史失败不计入下一轮")
    void resetOnSuccessClearsWindow() {
        LoginRateLimiter limiter = limiter(3, 300, true);
        MockHttpServletRequest request = requestFrom("10.0.0.3");

        limiter.consumeOrThrow(request, ACCOUNT);
        limiter.consumeOrThrow(request, ACCOUNT);
        assertEquals(2, limiter.currentAttempts(request, ACCOUNT));

        limiter.resetOnSuccess(request, ACCOUNT);

        assertEquals(0, limiter.currentAttempts(request, ACCOUNT));
        // 归一化口径必须一致，否则成功登录后清不掉计数
        limiter.consumeOrThrow(request, ACCOUNT);
        assertEquals(1, limiter.currentAttempts(request, ACCOUNT));
    }

    @Test
    @DisplayName("enabled=false 时一次都不计数（压测/集成测试自关）")
    void disabledLimiterNeverCounts() {
        LoginRateLimiter limiter = limiter(1, 300, false);
        MockHttpServletRequest request = requestFrom("10.0.0.4");

        for (int i = 0; i < 50; i++) {
            limiter.consumeOrThrow(request, ACCOUNT);
        }

        assertEquals(0, limiter.currentAttempts(request, ACCOUNT),
                "关闭状态下既不该拒绝，也不该留下计数");
    }

    @Test
    @DisplayName("窗口届满自动从头计数，不会永久锁死")
    void windowExpires() throws InterruptedException {
        LoginRateLimiter limiter = limiter(1, 1, true);
        MockHttpServletRequest request = requestFrom("10.0.0.5");

        limiter.consumeOrThrow(request, ACCOUNT);
        assertThrows(BusinessException.class, () -> limiter.consumeOrThrow(request, ACCOUNT));

        // windowSeconds 取整到秒，睡眠 1.1s 保证跨过一个完整窗口
        Thread.sleep(1_100L);

        assertDoesNotThrow(() -> limiter.consumeOrThrow(request, ACCOUNT));
    }

    @Test
    @DisplayName("客户端 IP 取值优先级：X-Real-IP > X-Forwarded-For 首项 > TCP 对端")
    void resolvesClientIpWithProxyHeaders() {
        MockHttpServletRequest real = new MockHttpServletRequest();
        real.addHeader("X-Real-IP", "203.0.113.7");
        real.addHeader("X-Forwarded-For", "198.51.100.1, 10.0.0.1");
        real.setRemoteAddr("10.0.0.1");
        assertEquals("203.0.113.7", LoginRateLimiter.resolveClientIp(real),
                "Nginx 用 $remote_addr 覆写 X-Real-IP，经代理部署时它最可信");

        MockHttpServletRequest onlyXff = new MockHttpServletRequest();
        onlyXff.addHeader("X-Forwarded-For", "198.51.100.1, 10.0.0.2");
        onlyXff.setRemoteAddr("10.0.0.2");
        assertEquals("198.51.100.1", LoginRateLimiter.resolveClientIp(onlyXff),
                "XFF 第一项是最原始客户端，后面的都是代理");

        MockHttpServletRequest direct = new MockHttpServletRequest();
        direct.setRemoteAddr("127.0.0.1");
        assertEquals("127.0.0.1", LoginRateLimiter.resolveClientIp(direct));
    }

    @Test
    @DisplayName("跟踪键总数被 maxTrackedKeys 封顶：防御机制自身不能变成 DoS 目标")
    void purgesWhenOversized() {
        LoginRateLimitProperties props = new LoginRateLimitProperties();
        props.setMaxAttempts(100);
        props.setMaxTrackedKeys(50);
        LoginRateLimiter limiter = new LoginRateLimiter(props);

        for (int i = 0; i < 200; i++) {
            limiter.consumeOrThrow(requestFrom("10.1." + (i / 256) + "." + (i % 256)), ACCOUNT);
        }

        assertTrue(limiter.trackedKeyCount() <= props.getMaxTrackedKeys(),
                "键数必须封顶，实际为 " + limiter.trackedKeyCount());
    }
}
