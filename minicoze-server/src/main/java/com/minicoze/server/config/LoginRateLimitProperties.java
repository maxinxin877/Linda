package com.minicoze.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 登录限流配置（前缀 minicoze.security.login-rate-limit），对应审查报告 P3 4.5。
 *
 * <p>刻意全部给默认值：不写任何 yml 也能生效，配置只用于联调时放宽或关掉。
 */
@ConfigurationProperties(prefix = "minicoze.security.login-rate-limit")
public class LoginRateLimitProperties {

    /** 总开关。压测或批量集成测试时可设 false 关掉，避免自己被限住误判成 bug */
    private boolean enabled = true;

    /** 同一「客户端 IP + 目标账号」在 windowSeconds 内最多允许多少次登录尝试 */
    private int maxAttempts = 10;

    /** 计数窗口长度（秒）。窗口届满后计数自动归零 */
    private long windowSeconds = 300;

    /**
     * 最多同时跟踪多少个计数键。纯内存实现没有过期回收，靠这个阈值做机会式清理 ——
     * 宁可少限几次，也不能让攻击者用海量随机账号把堆打满。
     */
    private int maxTrackedKeys = 10_000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public long getWindowSeconds() {
        return windowSeconds;
    }

    public void setWindowSeconds(long windowSeconds) {
        this.windowSeconds = windowSeconds;
    }

    public int getMaxTrackedKeys() {
        return maxTrackedKeys;
    }

    public void setMaxTrackedKeys(int maxTrackedKeys) {
        this.maxTrackedKeys = maxTrackedKeys;
    }
}
