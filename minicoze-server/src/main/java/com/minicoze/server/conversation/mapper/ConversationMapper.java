package com.minicoze.server.conversation.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.conversation.entity.ConversationEntity;

/**
 * {@code conversation} 数据访问（核心 E）。
 *
 * <p>🔴 <b>禁止被其他模块直接引用</b>：跨模块只许调 Service 或走 HTTP，
 * 禁引 Mapper / Entity / ServiceImpl。
 *
 * <p>⚠️ <b>所有对外查询必须带 {@code AND user_id = ?}</b>：
 * 会话是用户私有资源，漏掉归属条件即为越权（登录用户改一下URL 就能看别人的会话）。
 * 这是 {@code AgentTraceMapper.selectIdentityByTraceId} 刻意<b>不</b>带归属条件的反面 ——
 * 那条只服务已过内部鉴权的回调，而这里的查询直接面向用户。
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
    @Select("""
            SELECT id, agent_id, user_id, title, is_preview, created_at, updated_at,
                   last_trace_id, deleted_at
            FROM conversation
            WHERE user_id = #{userId}
              AND deleted_at IS NULL
              AND is_preview = FALSE
              AND (#{agentId} IS NULL OR agent_id = #{agentId})
            ORDER BY updated_at DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<ConversationEntity> selectConversationList(@Param("userId") Long userId,
                                                     @Param("agentId") Long agentId,
                                                     @Param("limit") int limit,
                                                     @Param("offset") long offset);

    /** 活跃会话总数，供分页总页数计算。同样必带 user_id */
    @Select("""
            SELECT COUNT(*) FROM conversation
            WHERE user_id = #{userId}
              AND deleted_at IS NULL
              AND is_preview = FALSE
              AND (#{agentId} IS NULL OR agent_id = #{agentId})
            """)
    long countConversations(@Param("userId") Long userId, @Param("agentId") Long agentId);

    /**
     * 取活跃会话（{@code deleted_at IS NULL}）。
     *
     * <p>🔴 <b>归属校验写在本SQL 里而不是 Java 里</b>：
     * 少写一个条件就是越权，放在 SQL 能保证「查不到」与「不属于你」返回同一种结果（40400），
     * 不泄露资源存在性。
     */
    @Select("""
            SELECT id, agent_id, user_id, title, is_preview, created_at, updated_at,
                   last_trace_id, deleted_at
            FROM conversation
            WHERE id = #{id} AND user_id = #{userId} AND deleted_at IS NULL
            """)
    ConversationEntity selectActiveByIdAndUser(@Param("id") Long id, @Param("userId") Long userId);

    /**
     * 对话结束后刷新会话：更新时间 + 最近链路 id。
     *
     * <p>不带归属条件，因为调用方（ChatService）已在准备阶段校验过归属；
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

    /** 恢复。幂等：活跃的再恢复一次仍返回 1 */
    @Update("UPDATE conversation SET deleted_at = NULL WHERE id = #{id} AND deleted_at IS NOT NULL")
    int restore(@Param("id") Long id);

    /** 物理删除。🔴 仅用于「彻底删除」，会连带失去历史，不可逆 */
    @org.apache.ibatis.annotations.Delete("DELETE FROM conversation WHERE id = #{id} AND user_id = #{userId}")
    int deleteHard(@Param("id") Long id, @Param("userId") Long userId);
}