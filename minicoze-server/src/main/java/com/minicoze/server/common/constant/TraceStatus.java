package com.minicoze.server.common.constant;

/**
 * {@code agent_trace.status} 取值。
 *
 * <p>🔴 用 String 常量而非 Java enum：团队规范「枚举用 {@code VARCHAR + CHECK} 不用 PG ENUM」。
 *
 * <p>状态机：{@code RUNNING → SUCCEEDED / FAILED / ABORTED / TIMEOUT}。
 *
 * <p>🔴 <b>终态 UPDATE 必须带 {@code WHERE status = 'RUNNING'}</b>：
 * 流式与中断接口可能同时到达同一 traceId，不加此条件会出现「后写覆盖先写」——
 * 例如用户点停止（ABORTED）后流刚好正常结束（SUCCEEDED），用户看到的却是 SUCCEEDED。
 */
public final class TraceStatus {

    public static final String RUNNING = "RUNNING";
    public static final String SUCCEEDED = "SUCCEEDED";
    public static final String FAILED = "FAILED";
    /** 用户主动中断 */
    public static final String ABORTED = "ABORTED";
    /** 超过 timeoutSeconds 上限 */
    public static final String TIMEOUT = "TIMEOUT";

    private TraceStatus() {
    }
}