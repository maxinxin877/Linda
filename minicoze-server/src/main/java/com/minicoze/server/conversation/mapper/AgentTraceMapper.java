package com.minicoze.server.conversation.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.conversation.entity.AgentTraceEntity;
import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Delete;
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
     * 只允许内部回调（已过 X-Service-Token）使用。对外必须用
     * {@link #selectByTraceIdAndUser}——复用本方法等于越权。
     *
     * @return 命中返回单行，未命中返回 null
     */
    @Select("SELECT trace_id, conversation_id, agent_id, user_id, status "
            + "FROM agent_trace WHERE trace_id = #{traceId}")
    AgentTraceEntity selectIdentityByTraceId(String traceId);

    // 以下为对外查询，与上方内部反查形成对照

    /** 对外链路详情：必须带 {@code AND user_id = ?}，漏掉即为越权 */
    @Select("SELECT * FROM agent_trace WHERE trace_id = #{traceId} AND user_id = #{userId}")
    AgentTraceEntity selectByTraceIdAndUser(@Param("traceId") String traceId,
                                            @Param("userId") Long userId);

    /**
     * 统计某会话关联的链路条数。
     *
     * 目前只有清理任务用：删除会话前记一笔「当时有多少次调用」进审计表。
     * 链路本身不随会话删除，这里只做留档。
     */
    @Select("SELECT COUNT(*) FROM agent_trace WHERE conversation_id = #{conversationId}")
    long countByConversation(@Param("conversationId") Long conversationId);

    /**
     * 对外链路列表。归属条件同样写进 SQL。
     *
     * 三个筛选占位符都必须显式 CAST：JDBC 占位符不带类型，PG 报
     * {@code could not determine data type of parameter $2}。
     *
     * {@code conversationId} / {@code agentId} 是可选筛选，不能直接写
     * {@code conversation_id = #{conversationId}} —— 传 null 时条件恒为 unknown，
     * 结果为空集（不是"不过滤"，是"查不到"）。
     *
     * 索引（V1.4 / V1.4.1）：无筛选走 idx_trace_user_time；传 conversationId 走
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

    /**
     * 工作台聚合统计：按时间窗口汇总当前用户的链路。
     *
     * 为什么不让前端拿列表自己算：列表接口没有 total，
     * 前端只能算"最近 50 条"，于是"成功率"变成"这 50 条的成功率"——
     * 窗口随翻页漂移，用户看到的数字会自己变。这里用真正的
     * {@code started_at >= since} 时间窗口，口径稳定。
     *
     * 只统计顶层链路（{@code parent_trace_id IS NULL}）：
     * 工具/工作流内部再发起的子链路挂在父链路上，算进来会把
     * "用户发起了几次对话"夸大成"系统跑了多少次调用"。
     *
     * {@code since} 必须显式 CAST：JDBC 占位符无类型，PG 会报
     * {@code could not determine data type of parameter}。
     */
    @Select("""
            SELECT COUNT(*) AS totalCount,
                   COUNT(*) FILTER (WHERE status = 'SUCCEEDED') AS succeededCount,
                   COUNT(*) FILTER (WHERE status = 'FAILED' OR status = 'TIMEOUT') AS failedCount,
                   COUNT(*) FILTER (WHERE status = 'ABORTED') AS abortedCount,
                   COUNT(*) FILTER (WHERE status = 'RUNNING') AS runningCount,
                   COALESCE(SUM(total_tokens), 0) AS totalTokens,
                   COALESCE(ROUND(AVG(total_tokens)), 0) AS avgTokens,
                   COALESCE(ROUND(AVG(first_token_ms)), 0) AS avgFirstTokenMs,
                   COALESCE(ROUND(AVG(duration_ms)), 0) AS avgDurationMs,
                   COALESCE(PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY duration_ms), 0) AS p50DurationMs,
                   COALESCE(PERCENTILE_CONT(0.95) WITHIN GROUP (ORDER BY duration_ms), 0) AS p95DurationMs
            FROM agent_trace
            WHERE user_id = #{userId}
              AND parent_trace_id IS NULL
              AND started_at >= CAST(#{since} AS TIMESTAMP)
            """)
    TraceStatsRow selectStats(@Param("userId") Long userId,
                              @Param("since") LocalDateTime since);

    /**
     * 工作台每日趋势：按天汇总运行次数与平均耗时。
     *
     * 用 {@code date_trunc('day', ...)} 让 PG 直接按天分桶，
     * 前端不必自己解析时间戳分组（那种做法在时区边界上必错）。
     *
     * 没有数据的日期**不会出现在结果里**，补零由调用方做——
     * SQL 里生成日期序列要 union 一张日历表，对一个工作台小图不值得。
     */
    @Select("""
            SELECT date_trunc('day', started_at) AS day,
                   COUNT(*) AS totalCount,
                   COUNT(*) FILTER (WHERE status = 'FAILED' OR status = 'TIMEOUT') AS failedCount
            FROM agent_trace
            WHERE user_id = #{userId}
              AND parent_trace_id IS NULL
              AND started_at >= CAST(#{since} AS TIMESTAMP)
            GROUP BY day
            ORDER BY day
            """)
    List<TraceDailyRow> selectDailyStats(@Param("userId") Long userId,
                                         @Param("since") LocalDateTime since);

    /**
     * 按 traceId 取全字段（内部用，不对外暴露）
     */
    @Select("SELECT * FROM agent_trace WHERE trace_id = #{traceId}")
    AgentTraceEntity selectByTraceId(@Param("traceId") String traceId);

    /**
     * 链路收尾：RUNNING → 终态。
     *
     * {@code AND status = 'RUNNING'} 必需：流式与中断可能同时到达同一 traceId，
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
                tool_failed_count = COALESCE(#{toolFailedCount}, tool_failed_count),
                reference_count = COALESCE(#{referenceCount}, reference_count),
                first_token_ms = COALESCE(#{firstTokenMs}, first_token_ms),
                first_reasoning_ms = COALESCE(#{firstReasoningMs}, first_reasoning_ms),
                compress_cost_ms = COALESCE(#{compressCostMs}, compress_cost_ms),
                no_token = COALESCE(#{noToken}, no_token),
                duration_ms = COALESCE(#{durationMs}, duration_ms),
                model_id = COALESCE(#{modelId}, model_id),
                model_name = COALESCE(#{modelName}, model_name),
                error_code = #{errorCode},
                error_message = #{errorMessage},
                reasoning_tokens = COALESCE(#{reasoningTokens}, reasoning_tokens),
                finish_reason = COALESCE(#{finishReason}, finish_reason),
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
               @Param("toolFailedCount") Integer toolFailedCount,
               @Param("referenceCount") Integer referenceCount,
               @Param("firstTokenMs") Integer firstTokenMs,
               @Param("firstReasoningMs") Integer firstReasoningMs,
               @Param("durationMs") Integer durationMs,
               @Param("modelId") Long modelId,
               @Param("modelName") String modelName,
               @Param("errorCode") String errorCode,
               @Param("errorMessage") String errorMessage,
               @Param("reasoningTokens") Integer reasoningTokens,
               @Param("finishReason") String finishReason,
               @Param("compressCostMs") Integer compressCostMs,
               @Param("noToken") Boolean noToken,
               @Param("finishedAt") LocalDateTime finishedAt);

    /**
     * 中断链路 RUNNING → ABORTED。
     *
     * 带 user_id：不能只凭 traceId 让任何人中断他人链路。
     */
    @Update("""
            UPDATE agent_trace
            SET status = 'ABORTED', finished_at = #{now}, updated_at = #{now}
            WHERE trace_id = #{traceId} AND user_id = #{userId} AND status = 'RUNNING'
            """)
    int abort(@Param("traceId") String traceId,
              @Param("userId") Long userId,
              @Param("now") LocalDateTime now);

    /**
     * 扫描超时仍未收尾的链路，供定时任务回收。
     *
     * 与 {@link #abort} 的区别：不带 user_id —— 这是系统级回收，不是某个用户的中断请求。
     *
     * 为什么必须有这一步：终态是「先抢占、后写库」，进程被 kill 或线程池关停超时，
     * 链路就永久停在 RUNNING。实测库里存在 22 天前遗留的 RUNNING 记录，
     * 没有任何机制会回收它们。
     */
    @Select("""
            SELECT trace_id FROM agent_trace
            WHERE status = 'RUNNING' AND started_at < #{cutoff}
            ORDER BY started_at
            LIMIT #{limit}
            """)
    List<String> selectStaleRunning(@Param("cutoff") LocalDateTime cutoff,
                                    @Param("limit") int limit);

    /**
     * 把超时未收尾的链路落成 TIMEOUT。
     *
     * 用 TIMEOUT 而不是 ABORTED：这不是用户主动中断，也不是业务失败，
     * 而是「收尾机制本身没跑完」——单独一个状态才能统计出这类故障。
     */
    @Update("""
            UPDATE agent_trace
            SET status = 'TIMEOUT',
                error_code = #{errorCode},
                error_message = #{errorMessage},
                finished_at = #{now},
                updated_at = #{now}
            WHERE trace_id = #{traceId} AND status = 'RUNNING'
            """)
    int markStaleTimeout(@Param("traceId") String traceId,
                         @Param("errorCode") String errorCode,
                         @Param("errorMessage") String errorMessage,
                         @Param("now") LocalDateTime now);

    /**
     * 删除某条**预览**会话的全部链路记录。
     *
     * 与 ConversationPurgeJob「agent_trace 刻意不删」的原则不冲突：
     * 那条原则针对正式会话 —— 用户删了会话，但那段调用历史对排查仍有价值。
     * 预览会话不同：它是 Agent 搭建页「试聊」的产物，用户点清空就是要全部丢弃，
     * 这些记录既不承载业务价值，又会在链路追踪页制造噪音
     * （列表查询只按 user_id 过滤，预览记录会直接显示出来）。
     *
     * 必须 JOIN conversation 限定 is_preview = TRUE，不能只按 conversation_id 删：
     * 传进来的 id 来自请求，单靠上层判断不足以兜住误删正式会话链路的风险。
     */
    @Delete("""
            DELETE FROM agent_trace
            WHERE conversation_id = #{conversationId}
              AND EXISTS (
                  SELECT 1 FROM conversation c
                  WHERE c.id = #{conversationId} AND c.is_preview = TRUE
              )
            """)
    int deleteByPreviewConversation(@Param("conversationId") Long conversationId);
}
