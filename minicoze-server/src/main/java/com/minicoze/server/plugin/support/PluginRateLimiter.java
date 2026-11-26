package com.minicoze.server.plugin.support;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 插件级限流：按 pluginId 统计「最近一段时间调了多少次」，超了直接拒绝。
 *
 * 为什么限在插件这一层：Agent 级限流管的是一轮对话能调多少次工具，
 * HTTP 节点限的是一次运行能发几次请求，两者都看不到「某个插件被某个
 * 账号刷」——自建插件背后可能是付费第三方 API，或者本身就慢（天气 15s），
 * 一旦被循环节点或脚本反复调用，受影响的不是单次运行而是整个服务。
 *
 * 只统计「真正发起调用」的次数：被拒绝的请求不再计入窗口，
 * 否则持续请求会让窗口永远填满，恢复正常后还要再等一个窗口才放行。
 *
 * 内存实现，重启清零：这是保护性限流，短暂丢失不会造成数据错误；
 * 多实例部署下各实例独立计数，总量最多是单机上限 × 实例数，属于可接受误差。
 */
@Component
public class PluginRateLimiter {

    /** 窗口内允许的调用次数 */
    private final int perWindow;

    /** 窗口长度（毫秒） */
    private final long windowMs;

    /** 总开关：演示或压测时可以在不改代码的情况下关掉 */
    private final boolean enabled;

    /**
     * key = pluginId，value = 窗口内每次调用的时间戳。
     *
     * 队列在滑动中自我修剪，条目数以上线的插件数为上界，不需要额外的过期清理任务。
     */
    private final ConcurrentHashMap<Long, Deque<Long>> windows = new ConcurrentHashMap<>();

    public PluginRateLimiter(
            @Value("${minicoze.plugin.rate-limit-enabled:true}") boolean enabled,
            @Value("${minicoze.plugin.rate-limit-per-minute:60}") int perWindow,
            @Value("${minicoze.plugin.rate-limit-window-ms:60000}") long windowMs) {
        this.enabled = enabled;
        this.perWindow = perWindow;
        this.windowMs = windowMs <= 0 ? 60_000L : windowMs;
    }

    /**
     * 取一个调用名额。
     *
     * 参数非法（关闭、上限 <= 0）一律放行：限流配置写错时宁可放开也不能全拒，
     * 否则一次笔误会让所有插件调用变成 42900。
     */
    public boolean tryAcquire(Long pluginId) {
        if (!enabled || pluginId == null || perWindow <= 0) {
            return true;
        }
        long now = System.currentTimeMillis();
        Deque<Long> window = windows.computeIfAbsent(pluginId, key -> new ArrayDeque<>());
        // 只锁这一个插件的队列：不同插件并发互不阻塞
        synchronized (window) {
            while (!window.isEmpty() && now - window.peekFirst() >= windowMs) {
                window.pollFirst();
            }
            if (window.size() >= perWindow) {
                return false;
            }
            window.addLast(now);
            return true;
        }
    }

    /**
     * 取名额，拿不到就抛业务异常。
     *
     * 错误码用 RATE_LIMITED(42900) 而不是 PARAM_INVALID：调用方要能区分
     * 「我参数写错了，改了重试」和「我等一会儿再试」，两者处置方式不同。
     */
    public void acquire(Long pluginId, String toolCode) {
        if (!tryAcquire(pluginId)) {
            throw new BusinessException(ErrorCode.RATE_LIMITED,
                    "插件调用超过频率上限（" + perWindow + " 次 / " + (windowMs / 1000) + " 秒），请稍后重试"
                            + (toolCode == null || toolCode.isBlank() ? "" : "，工具: " + toolCode));
        }
    }

    /** 供测试与排障：清掉某个插件的窗口 */
    public void reset(Long pluginId) {
        if (pluginId != null) {
            windows.remove(pluginId);
        }
    }
}
