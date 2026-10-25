package com.minicoze.server.conversation.util;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;

/**
 * 雪花 ID 生成（核心 E 内部工具）。
 *
 * 为什么不用 DB 自增：团队规范明令「BIGINT 雪花主键，应用层生成，DB 不自增」——自增会在
 * 分库、导入他人数据、并发调试时集体失灵，且暴露业务量。
 *
 * 为什么统一从这里取而不直接调 {@code IdWorker}：三张表统一 {@code IdType.INPUT}，
 * 而 {@code agent_trace} 的主键是 {@code trace_id} 字符串——业务代码不必关心主键类型。
 */
public final class Ids {

    private Ids() {
    }

    /** 生成下一个雪花 ID。@return 64 位正数，趋势递增 */
    public static long nextId() {
        return IdWorker.getId();
    }
}