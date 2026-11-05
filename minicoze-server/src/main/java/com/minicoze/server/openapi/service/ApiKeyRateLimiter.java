package com.minicoze.server.openapi.service;

import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * API Key 限流器（核心 D），两道闸：
 * <ul>
 *   <li><b>QPS</b> —— 内存滑动窗口（1s），快、无 IO；重启清零（短窗口统计，丢了无所谓）</li>
 *   <li><b>日配额</b> —— 查 api_call_log 当日 count，必须准所以落库</li>
 * </ul>
 *
 * <p>⚠️ 配额从 {@link com.minicoze.server.openapi.ApiKeyContext} 拿：鉴权过滤器已经把
 * qpsLimit / dailyLimit 绑进上下文，这里<b>不用再查库</b>。
 *
 * <p>⚠️ 计数排除 error_code=42900（限流拒绝不占配额），见 ApiCallLogMapper#countQuotaUsed。
 */
@Component
public class ApiKeyRateLimiter {

    /**
     * 滑动窗口长度：1 秒
     */
    private static final long WINDOW_MS = 1_000L;

    private final ApiCallLogWriter apiCallLogWriter;

    /**
     * QPS 滑动窗口，key = apiKeyId。
     *
     * <p>条目不主动删除：数量以 api_key 表为上界，队列本身在滑动中自我修剪，不会无限增长。
     */
    private final ConcurrentHashMap<Long, Deque<Long>> qpsWindows = new ConcurrentHashMap<>();

    public ApiKeyRateLimiter(ApiCallLogWriter apiCallLogWriter) {
        this.apiCallLogWriter = apiCallLogWriter;
    }

    /**
     * 取一个 QPS 名额。qpsLimit 为 null 或 <=0 视为不限（守卫必须有，否则空值会当 0 用，全拒）。
     */
    public boolean tryAcquireQps(Long apiKeyId, Integer qpsLimit) {
        if (apiKeyId == null || qpsLimit == null || qpsLimit <= 0) {
            return true;
        }
        long now = System.currentTimeMillis();
        Deque<Long> window = qpsWindows.computeIfAbsent(apiKeyId, k -> new ArrayDeque<>());
        // 只锁这一个 Key 的队列：不同 Key 并发互不阻塞
        synchronized (window) {
            // 先把滑出 1s 窗口的时间戳淘汰掉
            while (!window.isEmpty() && now - window.peekFirst() >= WINDOW_MS) {
                window.pollFirst();
            }
            if (window.size() >= qpsLimit) {
                return false;
            }
            window.addLast(now);
            return true;
        }
    }

    /**
     * 日配额是否已用尽。⚠️ 计数排除 error_code=42900 的行。
     */
    public boolean isDailyQuotaExhausted(Long apiKeyId, Integer dailyLimit) {
        if (apiKeyId == null || dailyLimit == null || dailyLimit <= 0) {
            return false;
        }
        return apiCallLogWriter.countTodayUsed(apiKeyId) >= dailyLimit;
    }
}
