package com.minicoze.server.conversation.service;

/**
 * 雪花 ID 生成（核心 E 内部）。
 *
 * <p><b>为什么不用 DB 自增</b>：团队规范明令「BIGINT 雪花主键，应用层生成，DB 不自增」。
 * 自增 ID 会在分库、导入他人数据、并发调试时集体失灵，且会暴露业务量。
 *
 * <p><b>为什么不用 MyBatis-Plus 的 {@code IdWorker}</b>：它要求实体用
 * {@code IdType.ASSIGN_ID}，但本项目三张表统一 {@code IdType.INPUT}，
 * 且 agent_trace 的主键是 trace_id 字符串而非 BIGINT。统一走本接口，
 * 业务代码不必关心「主键到底是雪花还是 trace_id」。
 */
public interface IdGeneratorService {

    /** 生成下一个雪花 ID。@return 64 位正数，趋势递增 */
    long nextId();
}