package com.minicoze.server.conversation.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.conversation.entity.MessageEntity;

/**
 * {@code message} 数据访问（核心 E）。
 *
 * <p>🔴 同 {@code ConversationMapper}：禁止被其他模块直接引用。
 * 本表是<b>流水表，无 deleted_at</b>，所有 SQL 都不应出现该条件。
 */
@Mapper
public interface MessageMapper extends BaseMapper<MessageEntity> {

    /**
     * 历史消息分页：按 seq 倒序 + 游标（{@code seq < beforeSeq}）。
     *
     * <p>🔴 <b>排序只用 seq，绝不用 created_at</b>：TIMESTAMP 不写精度，
     * 一次发送的三行写入极易撞时刻，按created_at 排会乱序。
     *
     * @param conversationId 会话 id
     * @param beforeSeq      游标：只返回 seq 小于它的记录；首页传 null
     * @param limit          条数上限
     */
    @Select("""
            SELECT id, conversation_id, agent_version_id, role, content, model,
                   metadata, token_usage, error_message, created_at,
                   trace_id, seq, status, latency_ms, ttft_ms
            FROM message
            WHERE conversation_id = #{conversationId}
              AND (#{beforeSeq} IS NULL OR seq < #{beforeSeq})
            ORDER BY seq DESC
            LIMIT #{limit}
            """)
    List<MessageEntity> selectPageByConversation(@Param("conversationId") Long conversationId,
                                                 @Param("beforeSeq") Integer beforeSeq,
                                                 @Param("limit") int limit);

    /** 会话消息总数 */
    @Select("SELECT COUNT(*) FROM message WHERE conversation_id = #{conversationId}")
    long countByConversation(@Param("conversationId") Long conversationId);

    /**
     * 会话内当前最大 seq，供 {@code SeqAllocatorServiceImpl} 分配 {@code MAX+1}。
     *
     * <p>🔴 <b>返回值 0 表示该会话还没有任何消息</b>（COALESCE 的作用），
     * 调用方据此分配 seq=1。空会话返回 null 而非 0 会让 NPE 出现在业务层。
     */
    @Select("SELECT COALESCE(MAX(seq), 0) FROM message WHERE conversation_id = #{conversationId}")
    int selectMaxSeq(@Param("conversationId") Long conversationId);

    /**
     * assistant 占位消息收尾：{@code STREAMING → 终态}。
     *
     * <p>🔴 <b>{@code AND status = 'STREAMING'} 是必需的</b>：
     * 流式与中断接口可能同时到达，少了这个条件会出现「后写覆盖先写」——
     * 用户点了停止（ABORTED）后流刚好正常结束（SUCCEEDED），用户看到的却是 SUCCEEDED。
     *
     * @return 影响行数；0 表示已被中断接口抢先写过终态，调用方应放弃本次写入
     */
    @Update("""
            UPDATE message
            SET content = #{content},
                model = #{model},
                token_usage = #{tokenUsage},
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
}