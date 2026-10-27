package com.minicoze.server.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.knowledge.entity.AgentKbBindingEntity;
import java.math.BigDecimal;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** agent_kb_binding 持久层（纯注解，无 XML）。解绑 = 软删。 */
public interface AgentKbBindingMapper extends BaseMapper<AgentKbBindingEntity> {

    @Select("SELECT * FROM agent_kb_binding WHERE agent_id = #{agentId} AND deleted_at IS NULL ORDER BY created_at ASC")
    List<AgentKbBindingEntity> selectActiveByAgent(@Param("agentId") Long agentId);

    /** 含已软删行：重绑复用原行（复活），避免历史垃圾行堆积 */
    @Select("SELECT * FROM agent_kb_binding WHERE agent_id = #{agentId} AND knowledge_base_id = #{kbId} "
            + "ORDER BY deleted_at IS NULL DESC, id DESC LIMIT 1")
    AgentKbBindingEntity selectAnyByAgentAndKb(@Param("agentId") Long agentId, @Param("kbId") Long kbId);

    /**
     * PUT 全量覆盖：不再出现在列表中的有效绑定软删。
     * keepIds 为空时由调用方改用 softDeleteAllByAgent。
     */
    @Update({"<script>",
            "UPDATE agent_kb_binding SET deleted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP",
            "WHERE agent_id = #{agentId} AND deleted_at IS NULL AND knowledge_base_id NOT IN",
            "<foreach collection='keepIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>",
            "</script>"})
    int softDeleteByAgentExcluding(@Param("agentId") Long agentId, @Param("keepIds") List<Long> keepIds);

    @Update("UPDATE agent_kb_binding SET deleted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP "
            + "WHERE agent_id = #{agentId} AND deleted_at IS NULL")
    int softDeleteAllByAgent(@Param("agentId") Long agentId);

    @Update("UPDATE agent_kb_binding SET deleted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP "
            + "WHERE agent_id = #{agentId} AND knowledge_base_id = #{kbId} AND deleted_at IS NULL")
    int softDeleteOne(@Param("agentId") Long agentId, @Param("kbId") Long kbId);

    @Update("UPDATE agent_kb_binding SET deleted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP "
            + "WHERE knowledge_base_id = #{kbId} AND deleted_at IS NULL")
    int softDeleteByKb(@Param("kbId") Long kbId);

    /**
     * 幂等插入：同一 (agent, kb) 已有有效行时直接跳过，不抛唯一键冲突。
     *
     * <p>🔴 不能用「先 insert 再 catch DuplicateKeyException」的写法：PostgreSQL 上
     * 约束冲突会把事务置为 aborted（SQLSTATE 25P02），catch 里再查就会炸，
     * 整个请求 500。ON CONFLICT DO NOTHING 不会破坏事务状态。
     *
     * <p>冲突目标带 {@code WHERE deleted_at IS NULL}，与部分唯一索引
     * {@code uk_agent_kb_active} 的谓词一致，才能被 PG 推断到该索引。
     *
     * @return 实际插入行数：1 = 插入成功，0 = 已存在有效行（幂等跳过）
     */
    @Insert("INSERT INTO agent_kb_binding "
            + "(id, agent_id, knowledge_base_id, enabled, top_k, score_threshold, created_by, created_at, updated_at) "
            + "VALUES (#{id}, #{agentId}, #{knowledgeBaseId}, #{enabled}, #{topK}, #{scoreThreshold}, #{createdBy}, "
            + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP) "
            + "ON CONFLICT (agent_id, knowledge_base_id) WHERE deleted_at IS NULL DO NOTHING")
    int insertIgnore(@Param("id") Long id,
                     @Param("agentId") Long agentId,
                     @Param("knowledgeBaseId") Long knowledgeBaseId,
                     @Param("enabled") Boolean enabled,
                     @Param("topK") Integer topK,
                     @Param("scoreThreshold") BigDecimal scoreThreshold,
                     @Param("createdBy") Long createdBy);

    /** 重绑复活：更新参数并清空 deleted_at */
    @Update("UPDATE agent_kb_binding SET enabled = #{enabled}, top_k = #{topK}, score_threshold = #{scoreThreshold}, "
            + "deleted_at = NULL, updated_at = CURRENT_TIMESTAMP WHERE id = #{id}")
    int revive(@Param("id") Long id,
               @Param("enabled") boolean enabled,
               @Param("topK") Integer topK,
               @Param("scoreThreshold") BigDecimal scoreThreshold);
}