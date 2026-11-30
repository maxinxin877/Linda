package com.minicoze.server.agent.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.agent.entity.AgentVersionBindingSnapshotEntity;

@Mapper
public interface AgentVersionBindingSnapshotMapper extends BaseMapper<AgentVersionBindingSnapshotEntity> {
    @Select("SELECT * FROM agent_version_binding_snapshot "
            + "WHERE agent_id=#{agentId} AND agent_version_id=#{agentVersionId} "
            + "ORDER BY resource_type, sort_order, id")
    List<AgentVersionBindingSnapshotEntity> selectByVersion(
            @Param("agentId") Long agentId,
            @Param("agentVersionId") Long agentVersionId);
}
