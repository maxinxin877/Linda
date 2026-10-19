package com.minicoze.server.common.constant;

/**
 * {@code conversation} 的逻辑状态。
 *
 * <p>🔴 <b>不落独立 status 列</b>：状态完全由 {@code deleted_at} 表达，
 * 避免「status 说不存在、deleted_at 说是软删」的双列不一致。
 * 故本类只是逻辑常量，不对应任何 DB 列。
 *
 * <p>三态判定：
 * <ul>
 *   <li>{@link #ACTIVE}—— {@code deleted_at IS NULL}</li>
 *   <li>{@link #DELETED} —— {@code deleted_at IS NOT NULL}</li>
 *   <li>行不存在 —— 40400</li>
 * </ul>
 */
public final class ConversationStatus {

    public static final String ACTIVE = "ACTIVE";
    public static final String DELETED = "DELETED";

    private ConversationStatus() {
    }
}