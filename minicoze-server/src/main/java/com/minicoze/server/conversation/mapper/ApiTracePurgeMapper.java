package com.minicoze.server.conversation.mapper;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import com.minicoze.server.conversation.entity.AgentTraceEntity;

/**
 * 外部链路（SDK_API）保留期清理。
 *
 * 与 {@link ConversationPurgeLogMapper} 分开：那个按会话维度删，这个按链路维度删。
 * SDK 链路本来就没有会话（conversation_id 恒为 NULL），混在一张表里字段会大面积为空。
 *
 * <p>🔴 只处理 {@code trace_source = 'SDK_API'}。WEB_UI 链路不在此清理范围：
 * 它是用户在浏览器里操作的轨迹，与 Agent 调试强相关，保留价值高于外部调用记录。
 *
 * <p>🔴 只处理已结束（{@code status <> 'RUNNING'}）的链路。
 * 还在跑的链路随时可能被工具回调反查身份（{@code selectIdentityByTraceId}），
 * 删掉会让回调报「traceId 不存在或已失效」，正常的工具调用直接失败。
 */
@Mapper
public interface ApiTracePurgeMapper {

    /**
     * 取出到期的 SDK 链路。
     *
     * 按 started_at 排序而不是 created_at：两者对链路的语义相同，
     * 但 started_at 走部分索引 {@code idx_trace_sdk_purge_due}，created_at 会退化成全表扫。
     *
     * {@code runningCutoff} 是「RUNNING 兜底期限」，比 {@code cutoff} 更早。
     * 只排除**近期**还在跑的链路（可能随时被工具回调反查身份），
     * 但停留超过兜底期限仍是 RUNNING 的必须回收 —— 实测库里有 3 条已经
     * RUNNING 了 40 天的链路，是进程崩溃后没走到收尾的正常残留。
     * 若只写 {@code status <> 'RUNNING'}，这些永远删不掉，成了永久垃圾。
     *
     * limit 控批量：一次删太多会长时间持锁，影响在线的 SDK 调用。
     */
    @Select("""
            SELECT trace_id, conversation_id, agent_id, user_id, parent_trace_id,
                   trace_source, status, started_at, finished_at, created_at
            FROM agent_trace
            WHERE trace_source = 'SDK_API'
              AND started_at < #{cutoff}
              AND (status <> 'RUNNING' OR started_at < #{runningCutoff})
            ORDER BY started_at
            LIMIT #{limit}
            """)
    List<AgentTraceEntity> selectExpiredSdkTraces(@Param("cutoff") LocalDateTime cutoff,
                                                  @Param("runningCutoff") LocalDateTime runningCutoff,
                                                  @Param("limit") int limit);

    /** 该链路下的插件调用条数，清理前记审计 */
    @Select("SELECT COUNT(*) FROM plugin_invocation WHERE trace_id = #{traceId}")
    long countPluginInvocations(@Param("traceId") String traceId);

    /** 该链路下的知识库检索条数 */
    @Select("SELECT COUNT(*) FROM retrieve_trace WHERE trace_id = #{traceId}")
    long countRetrieveTraces(@Param("traceId") String traceId);

    /** 该链路下的工作流运行条数 */
    @Select("SELECT COUNT(*) FROM workflow_run WHERE trace_id = #{traceId}")
    long countWorkflowRuns(@Param("traceId") String traceId);

    /** 该链路下的 API 调用审计条数 */
    @Select("SELECT COUNT(*) FROM api_call_log WHERE trace_id = #{traceId}")
    long countApiCallLogs(@Param("traceId") String traceId);

    /*
     * 下面四个按 trace_id 单条删除，刻意不提供「按时间条件批量删」：
     * 那种写法条件一旦写错就是整表清空，而链路删了查不回来。
     * 删除顺序固定 child -> parent，虽然当前没有外键约束，
     * 但先删子表能保证任何时刻都不出现悬空引用。
     */

    @Delete("DELETE FROM plugin_invocation WHERE trace_id = #{traceId}")
    int deletePluginInvocations(@Param("traceId") String traceId);

    @Delete("DELETE FROM retrieve_trace WHERE trace_id = #{traceId}")
    int deleteRetrieveTraces(@Param("traceId") String traceId);

    @Delete("DELETE FROM workflow_run WHERE trace_id = #{traceId}")
    int deleteWorkflowRuns(@Param("traceId") String traceId);

    /** 调用审计表。SKD 调用日志属于外部客户的账单/审计凭证，保留期与链路一致 */
    @Delete("DELETE FROM api_call_log WHERE trace_id = #{traceId}")
    int deleteApiCallLogs(@Param("traceId") String traceId);

    /** 最后删链路本身 */
    @Delete("DELETE FROM agent_trace WHERE trace_id = #{traceId} AND trace_source = 'SDK_API'")
    int deleteTrace(@Param("traceId") String traceId);

    /*
     * 审计。注意：清理不删 message —— SDK 链路本就没有会话与消息（实测 0 条），
     * 所以不需要像会话清理那样删 message 表。
     */

    @Insert("""
            INSERT INTO api_trace_purge_log
                (id, trace_id, owner_user_id, agent_id, trace_source,
                 plugin_invocation_count, retrieve_trace_count, workflow_run_count,
                 api_call_log_count, started_at, purged_at)
            VALUES
                (#{id}, #{traceId}, #{ownerUserId}, #{agentId}, #{traceSource},
                 #{pluginInvocationCount}, #{retrieveTraceCount}, #{workflowRunCount},
                 #{apiCallLogCount}, #{startedAt}, #{purgedAt})
            """)
    int insertPurgeLog(@Param("id") Long id,
                       @Param("traceId") String traceId,
                       @Param("ownerUserId") Long ownerUserId,
                       @Param("agentId") Long agentId,
                       @Param("traceSource") String traceSource,
                       @Param("pluginInvocationCount") long pluginInvocationCount,
                       @Param("retrieveTraceCount") long retrieveTraceCount,
                       @Param("workflowRunCount") long workflowRunCount,
                       @Param("apiCallLogCount") long apiCallLogCount,
                       @Param("startedAt") LocalDateTime startedAt,
                       @Param("purgedAt") LocalDateTime purgedAt);
}
