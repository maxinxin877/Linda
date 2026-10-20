package com.minicoze.server.agent.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.agent.entity.AgentEntity;

@Mapper
public interface AgentMapper extends BaseMapper<AgentEntity> {

    @Select("SELECT * FROM agent WHERE id = #{agentId} AND created_by = #{userId} AND deleted_at IS NULL")
    AgentEntity selectOwnedActive(@Param("userId") Long userId, @Param("agentId") Long agentId);
}
