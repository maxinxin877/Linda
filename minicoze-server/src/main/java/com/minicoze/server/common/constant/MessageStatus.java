package com.minicoze.server.common.constant;

/**
 * {@code message.status} 取值。
 *
 * <p>🔴 用String 常量而非 Java enum：团队规范「枚举用 {@code VARCHAR + CHECK} 不用 PG ENUM」，
 * Java 侧对应地不引入枚举类型，避免读库时做值映射。
 *
 * <p>状态机：{@code STREAMING → COMPLETED / FAILED / ABORTED}。
 * 终态 UPDATE 必须带 {@code WHERE status = 'STREAMING'}，防止与中断接口重复写终态。
 */
public final class MessageStatus {

    /** 流式中（assistant 占位消息的初始状态） */
    public static final String STREAMING = "STREAMING";
    /** 正常结束 */
    public static final String COMPLETED = "COMPLETED";
    /** 失败结束。伴随 error_message */
    public static final String FAILED = "FAILED";
    /** 用户主动中断 */
    public static final String ABORTED = "ABORTED";

    private MessageStatus() {
    }
}