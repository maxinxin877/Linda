package com.minicoze.server.agent.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.agent.entity.AgentVersionEntity;

@Mapper
public interface AgentVersionMapper extends BaseMapper<AgentVersionEntity> {
    @Select("SELECT COALESCE(MAX(version_no), 0) FROM agent_version WHERE agent_id = #{agentId}")
    int maxVersionNo(@Param("agentId") Long agentId);
    @Select("SELECT * FROM agent_version WHERE id = #{versionId} AND agent_id = #{agentId}")
    AgentVersionEntity selectByVersionId(@Param("agentId") Long agentId, @Param("versionId") Long versionId);

    @Select("SELECT EXISTS (SELECT 1 FROM agent_version av "
            + "JOIN agent a ON a.id = av.agent_id "
            + "WHERE (av.model_config_id = #{modelConfigId} "
            + "OR av.vision_config_id = #{modelConfigId}) "
            + "AND a.deleted_at IS NULL)")
    boolean existsModelConfigReference(@Param("modelConfigId") Long modelConfigId);

    @Select("SELECT * FROM agent_version WHERE id = #{versionId} AND agent_id = #{agentId} AND version_type = 'DRAFT'")
    AgentVersionEntity selectDraft(@Param("versionId") Long versionId,
                                   @Param("agentId") Long agentId);
}
