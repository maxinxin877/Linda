package com.minicoze.server.conversation.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.conversation.entity.AgentTraceEntity;
import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * agent_trace 数据访问（核心 E）。禁止被其他模块直接引用。
 * 外部需要身份反查请调
 * {@link com.minicoze.server.conversation.service.AgentTraceQueryService}。
 */
@Mapper
public interface AgentTraceMapper extends BaseMapper<AgentTraceEntity> {

    /**
     * 按 traceId 反查身份（方案 A 核心）。刻意不加归属条件：user_id 正是要查的东西；
     * 也无 deleted_at 条件（流水表，无软删列）。
     *
     * 🔴 只允许内部回调（已过 X-Service-Token）使用。对外必须用
     * {@link #selectByTraceIdAndUser}——复用本方法等于越权。
     *
     * @return 命中返回单行，未命中返回 null
     */
    @Select("SELECT trace_id, conversation_id, agent_id, user_id, status "
            + "FROM agent_trace WHERE trace_id = #{traceId}")
    AgentTraceEntity selectIdentityByTraceId(String traceId);

    // ===== 以下为【对外】查询，与上方内部反查形成对照 =====

    /** 🔴 对外链路详情：必须带 {@code AND user_id = ?}，漏掉即为越权 */
    @Select("SELECT * FROM agent_trace WHERE trace_id = #{traceId} AND user_id = #{userId}")
    AgentTraceEntity selectByTraceIdAndUser(@Param("traceId") String traceId,
                                            @Param("userId") Long userId);

    /**
     * 对外链路列表。归属条件同样写进 SQL。
     *
     * <p>🔴 三个筛选占位符都必须显式 CAST：JDBC 占位符不带类型，PG 报
     * {@code could not determine data type of parameter $2}。
     *
     * <p>🔴 {@code conversationId} / {@code agentId} 是可选筛选，不能直接写
     * {@code conversation_id = #{conversationId}} —— 传 null 时条件恒为 unknown，
     * 结果为空集（不是"不过滤"，是"查不到"）。
     *
     * <p>索引（V1.4 / V1.4.1）：无筛选走 idx_trace_user_time；传 conversationId 走
     * idx_trace_conv_time；传 agentId 走 idx_trace_agent_time。
     */
    @Select("""
            SELECT * FROM agent_trace
            WHERE user_id = #{userId}
              AND (CAST(#{status} AS VARCHAR) IS NULL OR status = CAST(#{status} AS VARCHAR))
              AND (CAST(#{conversationId} AS BIGINT) IS NULL
                   OR conversation_id = CAST(#{conversationId} AS BIGINT))
              AND (CAST(#{agentId} AS BIGINT) IS NULL
                   OR agent_id = CAST(#{agentId} AS BIGINT))
            ORDER BY created_at DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<AgentTraceEntity> selectTraceList(@Param("userId") Long userId,
                                           @Param("status") String status,
                                           @Param("conversationId") Long conversationId,
                                           @Param("agentId") Long agentId,
                                           @Param("limit") int limit,
                                           @Param("offset") long offset);

    /** 按 traceId 取全字段（内部用，不对外暴露） */
    @Select("SELECT * FROM agent_trace WHERE trace_id = #{traceId}")
    AgentTraceEntity selectByTraceId(@Param("traceId") String traceId);

    /**
     * 链路收尾：RUNNING → 终态。
     *
     * 🔴 {@code AND status = 'RUNNING'} 必需：流式与中断可能同时到达同一 traceId，
     * 不加会出现「后写覆盖先写」——用户点了停止但流刚好正常结束。
     *
     * @return 影响行数；0 表示已被中断抢先写过
     */
    @Update("""
            UPDATE agent_trace
            SET status = #{status},
                prompt_tokens = COALESCE(#{promptTokens}, prompt_tokens),
                completion_tokens = COALESCE(#{completionTokens}, completion_tokens),
                total_tokens = COALESCE(#{totalTokens}, total_tokens),
                llm_call_count = COALESCE(#{llmCallCount}, llm_call_count),
                tool_call_count = COALESCE(#{toolCallCount}, tool_call_count),
                reference_count = COALESCE(#{referenceCount}, reference_count),
                first_token_ms = COALESCE(#{firstTokenMs}, first_token_ms),
                duration_ms = COALESCE(#{durationMs}, duration_ms),
                model_id = COALESCE(#{modelId}, model_id),
                model_name = COALESCE(#{modelName}, model_name),
                error_code = #{errorCode},
                error_message = #{errorMessage},
                finished_at = #{finishedAt},
                updated_at = #{finishedAt}
            WHERE trace_id = #{traceId} AND status = 'RUNNING'
            """)
    int finish(@Param("traceId") String traceId,
               @Param("status") String status,
               @Param("promptTokens") Integer promptTokens,
               @Param("completionTokens") Integer completionTokens,
               @Param("totalTokens") Integer totalTokens,
               @Param("llmCallCount") Integer llmCallCount,
               @Param("toolCallCount") Integer toolCallCount,
               @Param("referenceCount") Integer referenceCount,
               @Param("firstTokenMs") Integer firstTokenMs,
               @Param("durationMs") Integer durationMs,
               @Param("modelId") Long modelId,
               @Param("modelName") String modelName,
               @Param("errorCode") String errorCode,
               @Param("errorMessage") String errorMessage,
               @Param("finishedAt") LocalDateTime finishedAt);

    /**
     * 中断链路 RUNNING → ABORTED。
     *
     * 🔴 带 user_id：不能只凭 traceId 让任何人中断他人链路。
     */
    @Update("""
            UPDATE agent_trace
            SET status = 'ABORTED', finished_at = #{now}, updated_at = #{now}
            WHERE trace_id = #{traceId} AND user_id = #{userId} AND status = 'RUNNING'
            """)
    int abort(@Param("traceId") String traceId,
              @Param("userId") Long userId,
              @Param("now") LocalDateTime now);
}
