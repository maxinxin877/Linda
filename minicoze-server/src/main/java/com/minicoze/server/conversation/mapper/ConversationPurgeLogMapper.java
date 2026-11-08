package com.minicoze.server.conversation.mapper;

import java.time.LocalDateTime;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 会话清理审计。
 *
 * 会话与会话消息物理删除后无法恢复，至少要把「删了哪些、删了多少」落到库里。
 * 刻意只记 id 与计数：内容已经删了，再留一份等于没删。
 */
@Mapper
public interface ConversationPurgeLogMapper {

    /** 写一条清理记录。id 由应用层雪花生成，与项目其他表一致 */
    @Insert("""
            INSERT INTO conversation_purge_log
                (id, conversation_id, owner_user_id, agent_id,
                 message_count, trace_count, deleted_at, purged_at)
            VALUES
                (#{id}, #{conversationId}, #{ownerUserId}, #{agentId},
                 #{messageCount}, #{traceCount}, #{deletedAt}, #{purgedAt})
            """)
    int insert(@Param("id") Long id,
               @Param("conversationId") Long conversationId,
               @Param("ownerUserId") Long ownerUserId,
               @Param("agentId") Long agentId,
               @Param("messageCount") int messageCount,
               @Param("traceCount") int traceCount,
               @Param("deletedAt") LocalDateTime deletedAt,
               @Param("purgedAt") LocalDateTime purgedAt);

    /** 统计某时间点之后清理掉的消息条数，供运维核对保留期是否被遵守 */
    @Select("""
            SELECT COALESCE(SUM(message_count), 0)
            FROM conversation_purge_log
            WHERE purged_at >= #{since}
            """)
    long sumMessageCountSince(@Param("since") LocalDateTime since);
}
