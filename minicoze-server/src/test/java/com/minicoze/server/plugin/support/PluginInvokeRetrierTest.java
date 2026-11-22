package com.minicoze.server.plugin.support;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 重试策略测试。
 *
 * 为什么必须测：重试的两种错误方向都很贵 —— 该重试却不重试（抖一下就失败）、
 * 不该重试却重试（业务错误被重放，一次调用变三次、还可能重复扣费）。
 * 所以既要验证传输层失败被重试，也要有业务/参数错误不被重试的对照用例。
 */
class PluginInvokeRetrierTest {

    private static ResourceAccessException timeout() {
        return new ResourceAccessException("read timed out", new IOException("timeout"));
    }

    @Test
    void returnsFirstSuccessWithoutRetry() {
        AtomicInteger calls = new AtomicInteger();
        List<String> retries = new ArrayList<>();

        String result = PluginInvokeRetrier.execute(
                () -> {
                    calls.incrementAndGet();
                    return "ok";
                },
                2, 0, (attempt, attempts, cause, sleepMs) -> retries.add("retry"));

        assertEquals("ok", result);
        assertEquals(1, calls.get(), "首次成功不应重试");
        assertTrue(retries.isEmpty());
    }

    @Test
    void retriesOnceAfterTransportFailureThenSucceeds() {
        AtomicInteger calls = new AtomicInteger();
        List<Integer> retryAttempts = new ArrayList<>();

        String result = PluginInvokeRetrier.execute(
                () -> {
                    if (calls.incrementAndGet() == 1) {
                        throw timeout();
                    }
                    return "second";
                },
                2, 0, (attempt, attempts, cause, sleepMs) -> retryAttempts.add(attempt));

        assertEquals("second", result);
        assertEquals(2, calls.get());
        assertEquals(List.of(1), retryAttempts, "重试回调要报出第几次失败触发了重试");
    }

    @Test
    void throwsLastErrorAfterAllAttemptsExhausted() {
        AtomicInteger calls = new AtomicInteger();

        ResourceAccessException error = assertThrows(ResourceAccessException.class,
                () -> PluginInvokeRetrier.execute(
                        () -> {
                            calls.incrementAndGet();
                            throw timeout();
                        },
                        3, 0, null));

        assertEquals(3, calls.get(), "maxAttempts=3 必须真的试三次");
        assertTrue(error.getMessage().contains("read timed out"));
    }

    @Test
    void doesNotRetryBusinessOrClientErrors() {
        AtomicInteger calls = new AtomicInteger();

        HttpClientErrorException badRequest = HttpClientErrorException.create(
                HttpStatus.BAD_REQUEST, "Bad Request", null, null, null);

        assertThrows(HttpClientErrorException.class,
                () -> PluginInvokeRetrier.execute(
                        () -> {
                            calls.incrementAndGet();
                            throw badRequest;
                        },
                        3, 0, null));

        assertEquals(1, calls.get(), "4xx 参数错误重试只会放大错误");
    }

    @Test
    void nonPositiveAttemptsMeansSingleTry() {
        AtomicInteger calls = new AtomicInteger();

        String result = PluginInvokeRetrier.execute(
                () -> {
                    calls.incrementAndGet();
                    return "once";
                },
                0, 0, null);

        assertEquals("once", result);
        assertEquals(1, calls.get());
    }

    @Test
    void isRetryableOnlyForTransportFailures() {
        assertTrue(PluginInvokeRetrier.isRetryable(timeout()));
        assertTrue(!PluginInvokeRetrier.isRetryable(new IllegalStateException("boom")));
        assertTrue(!PluginInvokeRetrier.isRetryable(null));
    }
}
