package com.minicoze.server.conversation.mapper;

import java.util.List;

import org.apache.ibatis.annotations.*;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.conversation.entity.ConversationEntity;

/**
 * conversation 数据访问（核心 E）。
 *
 * 🔴 禁止被其他模块直接引用：跨模块只许调 Service 或走 HTTP。
 *
 * ⚠️ 所有对外查询必须带 {@code AND user_id = ?}：会话是用户私有资源，
 * 漏掉归属条件即为越权。（{@code AgentTraceMapper.selectIdentityByTraceId} 是反面例子，
 * 它只服务已过内部鉴权的回调。）
 */
@Mapper
public interface ConversationMapper extends BaseMapper<ConversationEntity> {

    /**
     * 会话列表：排除软删、预览态与零消息会话，按最近更新倒序。
     *
     * <p>🔴 带 {@code is_preview = FALSE}：预览会话不出现在列表里。但按 id 查详情
     * （{@link #selectActiveByIdAndUser}）刻意不带该条件——预览前端靠 start 帧下发的
     * conversationId 做停止与回显。「不出现在列表」≠「按 id 不可访问」。
     *
     * <p>🔴 带 {@code EXISTS}：过滤零消息会话。已有延迟创建，理论上不该有空会话；
     * 但 prepare 阶段若「会话已插、后续步骤异常」且回滚不彻底，仍会留下只有标题的空行。
     *
     * @param userId  当前用户（必带，归属校验）
     * @param agentId 按 Agent 筛选，可空
     * @param limit   条数上限
     * @param offset  偏移量
     */
    @Select("""
            SELECT id, agent_id, user_id, title, is_preview, created_at, updated_at,
                   last_trace_id, deleted_at
            FROM conversation c
            WHERE c.user_id = #{userId}
              AND c.deleted_at IS NULL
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
     * <p>🔴 {@code agentId} 占位符必须显式 CAST：PG 推断不出 null 比较的类型。
     *
     * <p>🔴 条件必须与 {@link #selectConversationList} <b>逐条一致</b>，尤其不能漏
     * {@code EXISTS}。口径不同步会出现「total 说有 3 页、翻到第 3 页是空的」。
     */
    @Select("""
            SELECT COUNT(*) FROM conversation c
            WHERE c.user_id = #{userId}
              AND c.deleted_at IS NULL
              AND c.is_preview = FALSE
              AND (CAST(#{agentId} AS BIGINT) IS NULL OR c.agent_id = CAST(#{agentId} AS BIGINT))
              AND EXISTS (SELECT 1 FROM message m WHERE m.conversation_id = c.id)
            """)
    long countConversations(@Param("userId") Long userId, @Param("agentId") Long agentId);

    /**
     * 取活跃会话（{@code deleted_at IS NULL}）。
     *
     * 🔴 归属校验写在 SQL 里而非 Java 里：这样「查不到」与「不属于你」返回同一结果
     * （40400），不泄露资源存在性。
     */
    @Select("""
            SELECT id, agent_id, user_id, title, is_preview, created_at, updated_at,
                   last_trace_id, deleted_at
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
     * ⚠️ 不能在 message 上加锁——{@code SELECT MAX(seq) ... FOR UPDATE} 是聚合查询，
     * PG 报 {@code FOR UPDATE is not allowed with aggregate functions}。
     *
     * ⚠️ 新建会话分支用不上本方法：并发请求各建各的会话，不存在争抢。
     */
    @Select("""
            SELECT id, agent_id, user_id, title, is_preview, created_at, updated_at,
                   last_trace_id, deleted_at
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

    /** 软删（归档）。幂等：已软删的再删一次仍返回 1 */
    @Update("UPDATE conversation SET deleted_at = #{now} WHERE id = #{id} AND deleted_at IS NULL")
    int softDelete(@Param("id") Long id, @Param("now") java.time.LocalDateTime now);

    /** 恢复。必须带 user_id 防越权 */
    @Update("UPDATE conversation SET deleted_at = NULL WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NOT NULL")
    int restoreWithUser(@Param("id") Long id, @Param("userId") Long userId);

    /** 重命名。带 user_id 防越权 */
    @Update("UPDATE conversation SET title = #{title}, updated_at = #{now} WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NULL")
    int rename(@Param("id") Long id,
               @Param("userId") Long userId,
               @Param("title") String title,
               @Param("now") java.time.LocalDateTime now);

    /** 物理删除，不可逆。🔴 仅用于「彻底删除」 */
    @Delete("DELETE FROM conversation WHERE id = #{id} AND user_id = #{userId}")
    int deleteHard(@Param("id") Long id, @Param("userId") Long userId);
}
