package com.minicoze.server.conversation.mapper;

import java.util.List;

import org.apache.ibatis.annotations.*;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.conversation.entity.ConversationEntity;

/**
 * conversation 数据访问（核心 E）。
 *
 * 禁止被其他模块直接引用：跨模块只许调 Service 或走 HTTP。
 *
 * 所有对外查询必须带 {@code AND user_id = ?}：会话是用户私有资源，
 * 漏掉归属条件即为越权。（{@code AgentTraceMapper.selectIdentityByTraceId} 是反面例子，
 * 它只服务已过内部鉴权的回调。）
 */
@Mapper
public interface ConversationMapper extends BaseMapper<ConversationEntity> {

    /**
     * 会话列表：排除软删、预览态与零消息会话，按最近更新倒序。
     *
     * 带 {@code is_preview = FALSE}：预览会话不出现在列表里。但按 id 查详情
     * （{@link #selectActiveByIdAndUser}）刻意不带该条件——预览前端靠 start 帧下发的
     * conversationId 做停止与回显。「不出现在列表」≠「按 id 不可访问」。
     *
     * 带 {@code EXISTS}：过滤零消息会话。已有延迟创建，理论上不该有空会话；
     * 但 prepare 阶段若「会话已插、后续步骤异常」且回滚不彻底，仍会留下只有标题的空行。
     *
     * @param userId  当前用户（必带，归属校验）
     * @param agentId 按 Agent 筛选，可空
     * @param limit   条数上限
     * @param offset  偏移量
     */
    @Select("""
            SELECT id, agent_id, user_id, title, is_preview, created_at, updated_at,
                   last_trace_id, deleted_at, archived_at
            FROM conversation c
            WHERE c.user_id = #{userId}
              AND c.deleted_at IS NULL
              AND c.archived_at IS NULL
              AND c.is_preview = FALSE
              AND (CAST(#{agentId} AS BIGINT) IS NULL OR c.agent_id = CAST(#{agentId} AS BIGINT))
              AND EXISTS (SELECT 1 FROM message m WHERE m.conversation_id = c.id)
            ORDER BY c.updated_at DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<ConversationEntity> selectConversationList(@Param("userId") Long userId,
                                                     @Param("agentId") Long agentId,
                                                     @Param("limit") int limit,
                                                     @Param("offset") long offset);

    /**
     * 活跃会话总数，供分页总页数计算。
     *
     * {@code agentId} 占位符必须显式 CAST：PG 推断不出 null 比较的类型。
     *
     * 条件必须与 {@link #selectConversationList} 逐条一致，尤其不能漏
     * {@code EXISTS}。口径不同步会出现「total 说有 3 页、翻到第 3 页是空的」。
     */
    @Select("""
            SELECT COUNT(*) FROM conversation c
            WHERE c.user_id = #{userId}
              AND c.deleted_at IS NULL
              AND c.archived_at IS NULL
              AND c.is_preview = FALSE
              AND (CAST(#{agentId} AS BIGINT) IS NULL OR c.agent_id = CAST(#{agentId} AS BIGINT))
              AND EXISTS (SELECT 1 FROM message m WHERE m.conversation_id = c.id)
            """)
    long countConversations(@Param("userId") Long userId, @Param("agentId") Long agentId);

    /**
     * 取活跃会话（{@code deleted_at IS NULL}）。
     *
     * 归属校验写在 SQL 里而非 Java 里：这样「查不到」与「不属于你」返回同一结果
     * （40400），不泄露资源存在性。
     */
    @Select("""
            SELECT id, agent_id, user_id, title, is_preview, created_at, updated_at,
                   last_trace_id, deleted_at, archived_at
            FROM conversation
            WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NULL
            """)
    ConversationEntity selectActiveByIdAndUser(@Param("id") Long id, @Param("userId") Long userId);

    /**
     * 同 {@link #selectActiveByIdAndUser}，但 {@code FOR UPDATE} 锁住会话行——
     * 分配 seq 前必须调它。
     *
     * 原因：seq 用 {@code SELECT MAX(seq)+1} 分配，两个并发请求同时读会拿到同一个 MAX
     * → 分配出相同 seq。实测无锁时出现 1:USER 1:USER 2:ASSISTANT 2:ASSISTANT。
     * 锁粒度是单个会话行：同会话 prepare 串行，不同会话完全并行。
     *
     * 不能在 message 上加锁——{@code SELECT MAX(seq) ... FOR UPDATE} 是聚合查询，
     * PG 报 {@code FOR UPDATE is not allowed with aggregate functions}。
     *
     * 新建会话分支用不上本方法：并发请求各建各的会话，不存在争抢。
     */
    @Select("""
            SELECT id, agent_id, user_id, title, is_preview, created_at, updated_at,
                   last_trace_id, deleted_at, archived_at
            FROM conversation
            WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NULL
            FOR UPDATE
            """)
    ConversationEntity selectActiveByIdAndUserForUpdate(@Param("id") Long id,
                                                          @Param("userId") Long userId);

    /**
     * 对话结束后刷新会话：更新时间 + 最近链路 id。
     *
     * 不带归属条件：调用方已在准备阶段校验过，且 id 来自刚落库的实体而非外部入参。
     */
    @Update("""
            UPDATE conversation
            SET updated_at = #{now}, last_trace_id = #{traceId}
            WHERE id = #{id} AND deleted_at IS NULL
            """)
    int touch(@Param("id") Long id,
              @Param("traceId") String traceId,
              @Param("now") java.time.LocalDateTime now);

    /**
     * 归档：写 archived_at，**不动 deleted_at**。
     *
     * 此前这里是软删（写 deleted_at），与回收站共用一个字段 —— 后果是用户点「归档」，
     * 会话直接出现在回收站里，两个入口指向同一批数据。
     *
     * 幂等：已归档的会话再归档一次不刷新时间戳（archived_at IS NULL 是条件），
     * 否则用户反复点击会把「归档时间」一直往后推，按时间排序就乱了。
     */
    @Update("""
            UPDATE conversation
            SET archived_at = #{now}
            WHERE id = #{id} AND archived_at IS NULL AND deleted_at IS NULL
            """)
    int archive(@Param("id") Long id, @Param("now") java.time.LocalDateTime now);

    /** 取消归档。幂等：未归档的取消一次返回 0，由上层当作成功 */
    @Update("""
            UPDATE conversation
            SET archived_at = NULL
            WHERE id = #{id} AND archived_at IS NOT NULL
            """)
    int unarchive(@Param("id") Long id);

    /**
     * 归档列表。必须带 agentId —— 按需求方口径，每个用户有自己的 Agent，
     * 归档列表是「某个 Agent 下的归档会话」，不提供跨 Agent 的全量查询。
     *
     * 同时排除已删除的：会话先归档后删除时，它属于回收站而不是归档列表。
     */
    @Select("""
            SELECT * FROM conversation
            WHERE user_id = #{userId} AND agent_id = #{agentId}
              AND archived_at IS NOT NULL
              AND deleted_at IS NULL
              AND is_preview = FALSE
            ORDER BY archived_at DESC, id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<ConversationEntity> selectArchived(@Param("userId") Long userId,
                                            @Param("agentId") Long agentId,
                                            @Param("limit") int limit,
                                            @Param("offset") long offset);

    /** 归档总数。条件必须与 {@link #selectArchived} 逐条一致，否则分页页数会漂 */
    @Select("""
            SELECT COUNT(*) FROM conversation
            WHERE user_id = #{userId} AND agent_id = #{agentId}
              AND archived_at IS NOT NULL
              AND deleted_at IS NULL
              AND is_preview = FALSE
            """)
    long countArchived(@Param("userId") Long userId, @Param("agentId") Long agentId);

    /**
     * 移入回收站：写删除时间与删除人。
     *
     * 与 {@link #softDelete} 的差别是带 user_id —— 回收站是可恢复的操作，
     * 归属校验必须写在 SQL 里，不能只靠上层先查一次（查完到删之间有时间窗）。
     *
     * 只对「未删除」的行生效：已删除的重复调用返回 0，由上层当作幂等成功处理。
     */
    @Update("""
            UPDATE conversation
            SET deleted_at = #{now}, deleted_by = #{userId}
            WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NULL
            """)
    int moveToRecycleBin(@Param("id") Long id,
                         @Param("userId") Long userId,
                         @Param("now") java.time.LocalDateTime now);

    /**
     * 按 agentId 批量移入回收站（Agent 被删除时级联处理它的全部会话）。
     *
     * 三个要点：
     * - 只处理 deleted_at IS NULL 的行：已在回收站的不重复写时间戳，
     *   已恢复的会话也不会被这条误删
     * - deleted_by 取 agent 的创建者：能删 Agent 的人就是会话的主人，
     *   这里不按 user_id 过滤，因为调用方已在校验过 Agent 归属
     * - 不带 purge_scheduled_at：走正常的保留期流程，不做特殊加速
     */
    @Update("""
            UPDATE conversation
            SET deleted_at = #{now}, deleted_by = #{userId}
            WHERE agent_id = #{agentId} AND deleted_at IS NULL
            """)
    int moveAllToRecycleBinByAgent(@Param("agentId") Long agentId,
                                   @Param("userId") Long userId,
                                   @Param("now") java.time.LocalDateTime now);

    /**
     * 恢复。必须带 user_id 防越权。
     *
     * 同时清空 purge_scheduled_at：已经进了清理候选的会话一旦被恢复，
     * 候选标记必须一起撤掉，否则它会在下一次清理时被删掉。
     */
    @Update("""
            UPDATE conversation
            SET deleted_at = NULL, deleted_by = NULL, purge_scheduled_at = NULL
            WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NOT NULL
            """)
    int restoreWithUser(@Param("id") Long id, @Param("userId") Long userId);

    /** 重命名。带 user_id 防越权 */
    @Update("UPDATE conversation SET title = #{title}, updated_at = #{now} WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NULL")
    int rename(@Param("id") Long id,
               @Param("userId") Long userId,
               @Param("title") String title,
               @Param("now") java.time.LocalDateTime now);

    /**
     * 回收站列表：只查已删除、未进入清理候选的会话。
     *
     * 为什么排除 purge_scheduled_at 非空的：那些已经过了保留期正在等物理删除，
     * 再让用户「恢复」会和清理任务抢同一行，恢复回来后又被删掉，体验更糟。
     */
    @Select("""
            SELECT id, agent_id, user_id, title, is_preview, created_at, updated_at,
                   last_trace_id, deleted_at, deleted_by, purge_scheduled_at
            FROM conversation
            WHERE user_id = #{userId}
              AND deleted_at IS NOT NULL
              AND purge_scheduled_at IS NULL
            ORDER BY deleted_at DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<ConversationEntity> selectRecycleBin(@Param("userId") Long userId,
                                              @Param("limit") int limit,
                                              @Param("offset") long offset);

    /** 回收站总数。条件必须与 {@link #selectRecycleBin} 逐条一致，否则分页页数会漂 */
    @Select("""
            SELECT COUNT(*) FROM conversation
            WHERE user_id = #{userId}
              AND deleted_at IS NOT NULL
              AND purge_scheduled_at IS NULL
            """)
    long countRecycleBin(@Param("userId") Long userId);

    /**
     * 查一条「已在回收站」的会话，用于把重复删除判定为幂等成功。
     *
     * 不能复用 {@link #selectActiveByIdAndUser}：那个带 {@code deleted_at IS NULL}，
     * 已删除的行永远查不到。
     */
    @Select("""
            SELECT id, agent_id, user_id, title, is_preview, created_at, updated_at,
                   last_trace_id, deleted_at, deleted_by, purge_scheduled_at
            FROM conversation
            WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NOT NULL
            """)
    ConversationEntity selectDeletedByIdAndUser(@Param("id") Long id, @Param("userId") Long userId);

    /**
     * 两段式清理第一段：给到期会话打候选标记。
     *
     * 只打标不删除，满缓冲期后才真删。缓冲期的意义：cron 配错、保留期算错、
     * 误判数据，都还有人工介入的窗口。会话一旦物理删除无法恢复。
     */
    @Update("""
            UPDATE conversation
            SET purge_scheduled_at = #{now}
            WHERE deleted_at IS NOT NULL
              AND deleted_at < #{cutoff}
              AND purge_scheduled_at IS NULL
            """)
    int markPurgeCandidates(@Param("cutoff") java.time.LocalDateTime cutoff,
                            @Param("now") java.time.LocalDateTime now);

    /** 两段式清理第二段：取出已等满缓冲期的候选会话，按标记时间排序，limit 控批量 */
    @Select("""
            SELECT id, agent_id, user_id, title, is_preview, created_at, updated_at,
                   last_trace_id, deleted_at, deleted_by, purge_scheduled_at
            FROM conversation
            WHERE purge_scheduled_at IS NOT NULL
              AND purge_scheduled_at < #{cutoff}
            ORDER BY purge_scheduled_at
            LIMIT #{limit}
            """)
    List<ConversationEntity> selectPurgeReady(@Param("cutoff") java.time.LocalDateTime cutoff,
                                              @Param("limit") int limit);

    /**
     * 物理删除。只应由清理任务调用，且必须按 id 单条删。
     *
     * 刻意不提供「按条件批量删」：那种写法条件一旦写错就是整表清空，
     * 而这张表删了恢复不了。
     */
    @Delete("DELETE FROM conversation WHERE id = #{id}")
    int purgeById(@Param("id") Long id);

    /**
     * 物理删除一条**预览**会话。
     *
     * 与 purgeById 分开的理由是防误删：这里是用户主动触发的，传进来的 id 来自请求，
     * 必须靠 WHERE 条件兜住，不能依赖调用方判断。条件里写死 is_preview = TRUE ——
     * 即便上层逻辑出错把正式会话 id 传进来，这条 SQL 也不会删掉任何正式会话。
     *
     * 带 user_id 是越权防线：预览会话同样是用户的私有数据。
     */
    @Delete("""
            DELETE FROM conversation
            WHERE id = #{id} AND user_id = #{userId} AND is_preview = TRUE
            """)
    int purgePreviewById(@Param("id") Long id, @Param("userId") Long userId);

    /**
     * 回写压缩摘要。
     *
     * 带条件更新，不用无脑覆盖：两个请求可能同时触发压缩，
     * 后写的会把先写的摘要盖掉，而先写的那份对应的摘要边界（summary_until_seq）
     * 可能已经更大——覆盖后摘要与边界就对不上了。
     *
     * 条件：只允许在「从未压缩过」或「新边界比旧边界更大」时写入。
     * 这样并发下只有覆盖范围更大的那份能落库，不会回退。
     */
    @Update("""
            UPDATE conversation
            SET summary = #{summary},
                summary_until_seq = #{untilSeq},
                summary_at = #{now},
                updated_at = #{now}
            WHERE id = #{id}
              AND deleted_at IS NULL
              AND (summary_until_seq IS NULL OR summary_until_seq < #{untilSeq})
            """)
    int writeSummary(@Param("id") Long id,
                     @Param("summary") String summary,
                     @Param("untilSeq") int untilSeq,
                     @Param("now") java.time.LocalDateTime now);

    /**
     * 只读摘要两列，供上下文组装使用。
     *
     * 不返回整个实体：组装上下文在流式线程里跑，没必要把软删、预览、
     * 回收站那一堆字段一起查回来。
     */
    @Select("""
            SELECT summary AS summary, summary_until_seq AS summaryUntilSeq
            FROM conversation
            WHERE id = #{id} AND deleted_at IS NULL
            """)
    ConversationSummary selectSummary(@Param("id") Long id);

    /** 摘要投影。字段为 null 表示该会话从未压缩过。 */
    record ConversationSummary(String summary, Integer summaryUntilSeq) {
    }
}
