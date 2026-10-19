package com.minicoze.server.agent.vo;

/**
 * {@code agent_trace} 状态常量。
 *
 * <p>放 VO 包而非 {@code common/constant}：目前只有 {@code AgentTracePrincipalVO} 消费，
 * 按团队规范「判不准先放模块内」就近放置。若conversation / message 落库也要用状态判断再上提。
 *
 * <p>🔴 用 {@code String} 而非 Java enum：团队规范「枚举用 VARCHAR + CHECK 不用 PG ENUM」，
 * Java 侧对应地不引入枚举类型，避免读库时做值映射。
 */
public final class AgentTraceConstants {

    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_SUCCEEDED = "SUCCEEDED";
    public static final String STATUS_FAILED = "FAILED";
    /** 用户主动中断 */
    public static final String STATUS_ABORTED = "ABORTED";
    public static final String STATUS_TIMEOUT = "TIMEOUT";

    private AgentTraceConstants() {
    }
}
