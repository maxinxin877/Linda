package com.minicoze.server.conversation.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.conversation.entity.MessageEntity;

/**
 * message 数据访问（核心 E）。禁止被其他模块直接引用。
 *
 * 本表是流水表，无 deleted_at，所有 SQL 都不应出现该条件。
 */
@Mapper
public interface MessageMapper extends BaseMapper<MessageEntity> {

    /**
     * 历史消息分页：按 seq 倒序 + 游标（{@code seq < beforeSeq}）。
     *
     * 排序只用 seq，绝不用 created_at：实测 Windows 上连续 5 次
     * {@code LocalDateTime.now()} 有 3 次完全相同（PG TIMESTAMP 精度 6 微秒，
     * 撞的是时钟分辨率）。created_at 相同的行相对顺序由物理位置决定，
     * 删行重插或 UPDATE 移动后会乱。复合排序 {@code created_at, id} 依赖雪花 ID
     * 单机有序性，多机部署不保证。
     *
     * 游标参数必须显式 CAST：JDBC 占位符不带类型，PG 报
     * {@code could not determine data type of parameter $2}（MySQL 能跑、换 PG 就炸）。
     *
     * @param beforeSeq 游标：只返回 seq 小于它的记录；首页传 null
     */
    @Select("""
            SELECT id, conversation_id, agent_version_id, role, content, model,
                   metadata, token_usage, error_message, created_at,
                   trace_id, seq, status, latency_ms, ttft_ms
            FROM message
            WHERE conversation_id = #{conversationId}
              AND (CAST(#{beforeSeq} AS INTEGER) IS NULL OR seq < CAST(#{beforeSeq} AS INTEGER))
            ORDER BY seq DESC
            LIMIT #{limit}
            """)
    List<MessageEntity> selectPageByConversation(@Param("conversationId") Long conversationId,
                                                 @Param("beforeSeq") Integer beforeSeq,
                                                 @Param("limit") int limit);

    /**
     * 取会话中 seq 最大的若干条，按 seq 正序返回。
     *
     * 与 {@link #selectPageByConversation} 的区别是排序方向：那个 DESC
     * （给前端分页，最新在前），这个 ASC（组装模型上下文，历史必须正序，
     * 否则模型看到的是倒序对话）。
     *
     * 用子查询而非「DESC LIMIT 后 Java 反转」：后者 LIMIT 的 N 与最终条数
     * 对不上（要先多取再裁），容易算错。
     *
     * @param limit 取最近多少条
     */
    @Select("""
            SELECT id, conversation_id, agent_version_id, role, content, model,
                   metadata, token_usage, error_message, created_at,
                   trace_id, seq, status, latency_ms, ttft_ms
            FROM message
            WHERE conversation_id = #{conversationId}
              AND seq IN (
                  SELECT seq FROM message
                  WHERE conversation_id = #{conversationId}
                  ORDER BY seq DESC
                  LIMIT #{limit}
              )
            ORDER BY seq ASC
            """)
    List<MessageEntity> selectRecentByConversation(@Param("conversationId") Long conversationId,
                                                    @Param("limit") int limit);

    /** 会话消息总数 */
    @Select("SELECT COUNT(*) FROM message WHERE conversation_id = #{conversationId}")
    long countByConversation(@Param("conversationId") Long conversationId);

    /**
     * 会话内当前最大 seq，供 SeqAllocatorServiceImpl 分配连续区间。
     *
     * COALESCE 保证空会话返回 0 而非 null，否则 NPE 会冒到业务层。
     */
    @Select("SELECT COALESCE(MAX(seq), 0) FROM message WHERE conversation_id = #{conversationId}")
    int selectMaxSeq(@Param("conversationId") Long conversationId);

    /**
     * assistant 占位消息收尾：STREAMING → 终态。
     *
     * {@code AND status = 'STREAMING'} 必需：流式与中断可能同时到达，
     * 少了会出现「后写覆盖先写」——用户点了停止但流刚好正常结束。
     *
     * {@code token_usage} 必须 CAST 成 jsonb：列是 JSONB 而入参是 JSON 字符串，
     * JDBC 按 varchar 传会类型不匹配。
     *
     * @return 影响行数；0 表示已被中断抢先写过终态，调用方应放弃本次写入
     */
    @Update("""
            UPDATE message
            SET content = #{content},
                model = #{model},
                token_usage = CAST(#{tokenUsage} AS jsonb),
                status = #{status},
                latency_ms = #{latencyMs},
                ttft_ms = #{ttftMs},
                error_message = #{errorMessage}
            WHERE id = #{id} AND status = 'STREAMING'
            """)
    int completeAssistant(@Param("id") Long id,
                          @Param("content") String content,
                          @Param("model") String model,
                          @Param("tokenUsage") String tokenUsage,
                          @Param("status") String status,
                          @Param("latencyMs") Integer latencyMs,
                          @Param("ttftMs") Integer ttftMs,
                          @Param("errorMessage") String errorMessage);

    /** 按 trace_id 反查本次链路产生的消息（链路详情用） */
    @Select("""
            SELECT id, conversation_id, agent_version_id, role, content, model,
                   metadata, token_usage, error_message, created_at,
                   trace_id, seq, status, latency_ms, ttft_ms
            FROM message WHERE trace_id = #{traceId} ORDER BY seq
            """)
    List<MessageEntity> selectByTraceId(@Param("traceId") String traceId);

    /**
     * 中断收尾：把某条 trace 下仍处于 STREAMING 的 assistant 消息置为 ABORTED。
     *
     * {@code AND status = 'STREAMING'} 不可省：中断接口与流线程可能同时到达，
     * 少了会把已 COMPLETED 的消息改写成 ABORTED（完整回答被标成已中止）。
     *
     * @return 影响行数。0 表示已无 STREAMING 消息（流已自然结束或不存在）
     */
    @Update("""
            UPDATE message
            SET status = #{status},
                content = COALESCE(NULLIF(#{content}, ''), content)
            WHERE trace_id = #{traceId}
              AND role = 'ASSISTANT'
              AND status = 'STREAMING'
            """)
    int abortAssistantByTraceId(@Param("traceId") String traceId,
                                @Param("status") String status,
                                @Param("content") String content);

    /**
     * 中断后补写已生成的部分内容。
     *
     * 与上面的区别：这里不能再要求 {@code status='STREAMING'}。
     * stop 线程先把 message 改成了 ABORTED，流线程随后才带着聚合内容来补写；
     * 若仍带 STREAMING 条件，这次更新永远匹配不到，用户点了停止就丢失已生成内容。
     *
     * {@code content = ''} 作为哨兵：只有「中断态且内容为空」才覆盖，
     * 不碰已经写入的内容，重复调用也安全。
     *
     * <p>🔴 状态条件必须同时包含 {@code FAILED}，不能只认 {@code ABORTED}。
     * 用户「点停止」和「直接断连接（关标签页 / 断网 / 刷新）」是两条不同路径：
     * 前者由 stop 线程把状态写成 ABORTED；后者由 {@code onError} 回调抢到终态、
     * 写成 FAILED。<b>两者都已有部分内容生成、都需要补写</b>。
     * 只认 ABORTED 时，客户端断开那条路径的 UPDATE 恒匹配 0 行——
     * 实测（真实环境，slow 模式收 3 token 后断 TCP）日志是
     * 「已保存部分内容 21 字符 生效行数=0」，用户刷新后那半段回答凭空消失。
     *
     * @return 影响行数。0 表示已有内容或消息不是可补写的中断态
     */
    @Update("""
            UPDATE message
            SET content = #{content}
            WHERE trace_id = #{traceId}
              AND role = 'ASSISTANT'
              AND status IN ('ABORTED', 'FAILED')
              AND content = ''
            """)
    int fillAbortedContent(@Param("traceId") String traceId,
                           @Param("content") String content);

    /**
     * 清理会话时删除其消息。只由清理任务调用。
     *
     * 为什么按 conversation_id 而不是先查 id 列表再逐条删：
     * 一个会话可能有几百条消息，逐条删会发出几百次往返。
     * 而这里的条件只有一个 id，写错了最多删掉一个会话的消息，
     * 不存在「条件漏写导致全表清空」的风险（对比：DELETE FROM message WHERE 1=1）。
     *
     * @return 删除条数，写入清理审计
     */
    @Delete("DELETE FROM message WHERE conversation_id = #{conversationId}")
    int deleteByConversation(@Param("conversationId") Long conversationId);
}
