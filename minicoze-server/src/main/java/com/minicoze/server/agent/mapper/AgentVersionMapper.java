package com.minicoze.server.agent.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.agent.entity.AgentVersionEntity;

@Mapper
public interface AgentVersionMapper extends BaseMapper<AgentVersionEntity> {

    @Select("SELECT * FROM agent_version WHERE id = #{versionId} AND agent_id = #{agentId} AND version_type = 'DRAFT'")
    AgentVersionEntity selectDraft(@Param("versionId") Long versionId,
                                   @Param("agentId") Long agentId);
}
