package com.minicoze.server.agent.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.agent.entity.AgentConfigSnapshotEntity;

@Mapper
public interface AgentConfigSnapshotMapper extends BaseMapper<AgentConfigSnapshotEntity> {

    @Select("SELECT * FROM agent_config_snapshot WHERE agent_version_id = #{agentVersionId}")
    AgentConfigSnapshotEntity selectByAgentVersionId(@Param("agentVersionId") Long agentVersionId);
}
