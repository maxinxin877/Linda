package com.minicoze.server.security;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.http.HttpServletRequest;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.config.LoginRateLimitProperties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 登录尝试限流 —— 审查报告 P3 4.5（此前登录接口可以被无限撞库）。
 *
 * <p>计数维度是「客户端 IP + 目标账号」两者取与，这是有意的：
 * <ul>
 *   <li>只按账号计：攻击者可以拿别人的账号把它锁死，正常用户从此登不进去（拒绝服务）。</li>
 *   <li>只按 IP 计：攻击者用代理池换 IP 即可无限试探同一账号。</li>
 *   <li>取与：单个 IP 对单个账号的慢速试探被封顶，且无法误伤他人。</li>
 * </ul>
 *
 * <p>🔴 <b>已知边界，不要当成完整解决方案</b>：
 * <ul>
 *   <li>纯进程内存实现，多实例部署时各算各的（本项目没有 Redis，与
 *       {@code JwtAuthenticationFilter} 逐请求查库比对 token_version 是同一个前提）。</li>
 *   <li>代理头仅在请求确实经过 Nginx 时可信（{@code deploy/nginx/nginx.conf} 已配置
 *       {@code X-Real-IP} 与 {@code X-Forwarded-For}）。若后端 8080 被直连，
 *       这两个头可以被伪造，届时限流退化为按直连方计数 —— 属纵深防御的一层，不是访问边界。</li>
 * </ul>
 */
@Component
public class LoginRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(LoginRateLimiter.class);

    private static final String X_REAL_IP = "X-Real-IP";
    private static final String X_FORWARDED_FOR = "X-Forwarded-For";

    private final LoginRateLimitProperties properties;

    /** key -> 当前窗口。固定窗口语义：窗口届满自动从头计数 */
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public LoginRateLimiter(LoginRateLimitProperties properties) {
        this.properties = properties;
    }

    /**
     * 记一次登录尝试并在超限时拒绝。
     * <p>必须在<b>校验口令之前</b>调用：只有失败才计数会让攻击者用「猜对的账号 + 猜错的密码」
     * 之外的路径绕开统计。
     */
    public void consumeOrThrow(HttpServletRequest request, String account) {
        if (!properties.isEnabled()) {
            return;
        }
        String clientIp = resolveClientIp(request);
        String key = keyOf(clientIp, account);
        long now = currentWindowStart();
        Window window = windows.compute(key, (ignored, existing) -> {
            if (existing == null || now - existing.startEpochSecond >= properties.getWindowSeconds()) {
                return new Window(now);
            }
            existing.attempts++;
            return existing;
        });
        purgeIfOversized(now);

        if (window.attempts > properties.getMaxAttempts()) {
            log.warn("登录尝试被限流: ip={} account={} attempts={} windowSeconds={}",
                    clientIp, account, window.attempts, properties.getWindowSeconds());
            // 42900 是团队错误码表里既有的码（HTTP 429），不需要新登记
            throw new BusinessException(ErrorCode.RATE_LIMITED,
                    "登录尝试过于频繁，请稍后再试");
        }
    }

    /** 登录成功后清零，避免同一 IP 的正常用户被历史尝试累积误伤 */
    public void resetOnSuccess(HttpServletRequest request, String account) {
        if (!properties.isEnabled()) {
            return;
        }
        windows.remove(keyOf(resolveClientIp(request), account));
    }

    /** 供测试与排障：当前 key 已计多少次（未启用或无记录返回 0） */
    public int currentAttempts(HttpServletRequest request, String account) {
        Window window = windows.get(keyOf(resolveClientIp(request), account));
        return window == null ? 0 : window.attempts;
    }

    /** 供测试与排障：当前跟踪多少个键，用于验证清理确实把规模封顶了 */
    public int trackedKeyCount() {
        return windows.size();
    }

    private long currentWindowStart() {
        return System.currentTimeMillis() / 1000L;
    }

    /**
     * 机会式清理：固定窗口不会自己删除旧键，海量随机账号会把堆打满。
     * 超过阈值时先清已过期的；若仍然过大（攻击正在进行）则整体重置 ——
     * 宁可暂时少限几次，也不能让防御机制本身成为 DoS 目标。
     */
    private void purgeIfOversized(long now) {
        if (windows.size() <= properties.getMaxTrackedKeys()) {
            return;
        }
        windows.entrySet().removeIf(entry ->
                now - entry.getValue().startEpochSecond >= properties.getWindowSeconds());
        if (windows.size() > properties.getMaxTrackedKeys()) {
            log.warn("登录限流计数键仍有 {} 个，整体重置", windows.size());
            windows.clear();
        }
    }

    private static String keyOf(String clientIp, String account) {
        // 账号必须归一后作 key，否则 User@X.com / user@x.com 会各得一份额度，变相把上限翻倍。
        // trim + toLowerCase 与 UserServiceImpl.normalizeAccount 同口径，但不能复用那个私有方法：
        // 它把空白串归成 null，拼进 key 会变成字面量 "null" 并与真实账号 "null" 撞桶，
        // 这里统一归成空串 —— 空账号本就查不到用户，共用一份额度即可。
        String normalizedAccount = account == null
                ? ""
                : account.trim().toLowerCase(Locale.ROOT);
        return clientIp + '|' + normalizedAccount;
    }

    /**
     * 取客户端 IP：{@code X-Real-IP} 优先（Nginx 用 {@code $remote_addr} 覆写，
     * 经代理部署时最可信），其次 {@code X-Forwarded-For} 的第一项（最原始客户端），
     * 都没有才回退到 TCP 对端地址。
     */
    static String resolveClientIp(HttpServletRequest request) {
        String realIp = request.getHeader(X_REAL_IP);
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        String forwarded = request.getHeader(X_FORWARDED_FOR);
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        String remote = request.getRemoteAddr();
        return remote == null ? "unknown" : remote;
    }

    private static final class Window {
        private final long startEpochSecond;
        private int attempts = 1;

        private Window(long startEpochSecond) {
            this.startEpochSecond = startEpochSecond;
        }
    }
}
