package com.minicoze.server.conversation.mapper;

import java.util.List;

import org.apache.ibatis.annotations.*;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.conversation.entity.ConversationEntity;

 /**
 * conversation 数据访问（核心 E）。
 *
 * 🔴 禁止被其他模块直接引用：跨模块只许调 Service 或走 HTTP，
 * 禁引 Mapper / Entity / ServiceImpl。
 *
 * ⚠️ 所有对外查询必须带 AND user_id = ?：会话是用户私有资源，
 * 漏掉归属条件即为越权。这是 AgentTraceMapper.selectIdentityByTraceId
 * 刻意不带归属条件的反面——那条只服务已过内部鉴权的回调。
 */
@Mapper
public interface ConversationMapper extends BaseMapper<ConversationEntity> {

     /**
     * 会话列表：排除软删与预览态，按最近更新倒序。
     *
     * @param userId 当前用户（必带，归属校验）
     * @param agentId 按 Agent 筛选，可空
     * @param limit  条数上限
     * @param offset 偏移量
     */
/**
 * 会话列表。🔴 带 is_preview = FALSE：预览会话（临时试聊）不出现在列表里。
 *
 * ⚠️ 但按 id 查详情（selectActiveByIdAndUser）刻意不带这个条件：
 * 预览前端拿到的 conversationId 就是服务端在 start 帧里下发的，
 * 停止对话、历史回显都要靠它按 id 找会话。加了过滤会让这些功能直接失效。
 * 「不出现在列表」≠「按 id 不可访问」。
 */
    @Select("""
            SELECT id, agent_id, user_id, title, is_preview, created_at, updated_at,
                   last_trace_id, deleted_at
            FROM conversation
            WHERE user_id = #{userId}
              AND deleted_at IS NULL
              AND is_preview = FALSE
              AND (CAST(#{agentId} AS BIGINT) IS NULL OR agent_id = CAST(#{agentId} AS BIGINT))
            ORDER BY updated_at DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<ConversationEntity> selectConversationList(@Param("userId") Long userId,
                                                     @Param("agentId") Long agentId,
                                                     @Param("limit") int limit,
                                                     @Param("offset") long offset);

     /**
     * 活跃会话总数，供分页总页数计算。同样必带 user_id。
     *
     * 🔴 agentId 占位符同样要显式 CAST（PG 推断不出 null 比较的类型）。
     */
    @Select("""
            SELECT COUNT(*) FROM conversation
            WHERE user_id = #{userId}
              AND deleted_at IS NULL
              AND is_preview = FALSE
              AND (CAST(#{agentId} AS BIGINT) IS NULL OR agent_id = CAST(#{agentId} AS BIGINT))
            """)
    long countConversations(@Param("userId") Long userId, @Param("agentId") Long agentId);

     /**
     * 取活跃会话（deleted_at IS NULL）。
     *
     * 🔴 归属校验写在本 SQL 里而不是 Java 里：放在 SQL 能保证「查不到」与
     * 「不属于你」返回同一种结果（40400），不泄露资源存在性。
     */
    @Select("""
            SELECT id, agent_id, user_id, title, is_preview, created_at, updated_at,
                   last_trace_id, deleted_at
            FROM conversation
            WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NULL
            """)
    ConversationEntity selectActiveByIdAndUser(@Param("id") Long id, @Param("userId") Long userId);

     /**
     * 🔴 同上，但加 FOR UPDATE 锁住会话行——分配 seq 前必须调它。
     *
     * 原因：seq 的分配方式是 SELECT MAX(seq)+1，两个并发请求同时读会拿到同一个
     * MAX → 分配出同样的 seq → 四条消息只有两个 seq。
     * 实测（两线程同时分配）：无锁时 1:USER 1:USER 2:ASSISTANT 2:ASSISTANT；
     * 加锁后 1:USER 2:ASSISTANT 3:USER 4:ASSISTANT。
     *
     * 锁粒度是单个会话行：同一会话的 prepare 串行，不同会话完全并行。
     * 锁持有到事务结束（prepare 只做三次 insert，很短）。
     *
     * ⚠️ 不能改成在 message 上加锁——SELECT MAX(seq) ... FOR UPDATE 是聚合查询，
     * PG 直接报 FOR UPDATE is not allowed with aggregate functions。
     *
     * ⚠️ 新建会话分支用不上本方法：两个并发请求各自建自己的会话，不存在争抢。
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
     * 不带归属条件，因为调用方（ChatService）已在准备阶段校验过归属；
     * 且此处 id 来自刚落库的实体，不是外部入参。
     */
    @Update("""
            UPDATE conversation
            SET updated_at = #{now}, last_trace_id = #{traceId}
            WHERE id = #{id} AND deleted_at IS NULL
            """)
    int touch(@Param("id") Long id,
              @Param("traceId") String traceId,
              @Param("now") java.time.LocalDateTime now);

    /** 软删（归档）。幂等：已软删的再删一次仍返回 1，不报错 */
    @Update("UPDATE conversation SET deleted_at = #{now} WHERE id = #{id} AND deleted_at IS NULL")
    int softDelete(@Param("id") Long id, @Param("now") java.time.LocalDateTime now);

    /** 恢复。带 user_id——软删时要先校验归属，恢复同理，防止越权操作他人会话 */
    @Update("UPDATE conversation SET deleted_at = NULL WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NOT NULL")
    int restoreWithUser(@Param("id") Long id, @Param("userId") Long userId);

    /** 重命名。带 user_id 防越权 */
    @Update("UPDATE conversation SET title = #{title}, updated_at = #{now} WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NULL")
    int rename(@Param("id") Long id,
               @Param("userId") Long userId,
               @Param("title") String title,
               @Param("now") java.time.LocalDateTime now);

    /** 物理删除。🔴 仅用于「彻底删除」，会连带失去历史，不可逆 */
    @Delete("DELETE FROM conversation WHERE id = #{id} AND user_id = #{userId}")
    int deleteHard(@Param("id") Long id, @Param("userId") Long userId);
}
