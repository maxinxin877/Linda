package com.minicoze.server.agent.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.agent.entity.AgentPluginBindingEntity;

@Mapper
public interface AgentPluginBindingMapper extends BaseMapper<AgentPluginBindingEntity> {

    @Select("SELECT * FROM agent_plugin_binding WHERE agent_id = #{agentId} AND enabled = TRUE AND deleted_at IS NULL ORDER BY sort_order, id")
    List<AgentPluginBindingEntity> selectActiveByAgentId(@Param("agentId") Long agentId);

    @Update("UPDATE agent_plugin_binding SET deleted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP WHERE agent_id = #{agentId} AND deleted_at IS NULL")
    int softDeleteActiveByAgentId(@Param("agentId") Long agentId);
}
