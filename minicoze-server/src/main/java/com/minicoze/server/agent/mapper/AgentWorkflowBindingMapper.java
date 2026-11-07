package com.minicoze.server.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.agent.entity.AgentWorkflowBindingEntity;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface AgentWorkflowBindingMapper extends BaseMapper<AgentWorkflowBindingEntity> {
    @Select("SELECT * FROM agent_workflow_binding "
            + "WHERE agent_id=#{agentId} AND enabled=TRUE "
            + "AND deleted_at IS NULL ORDER BY id")
    List<AgentWorkflowBindingEntity> selectActive(@Param("agentId") Long agentId);
    @Select("SELECT * FROM agent_workflow_binding WHERE agent_id=#{agentId} AND deleted_at IS NULL ORDER BY id")
    List<AgentWorkflowBindingEntity> selectAllActive(@Param("agentId") Long agentId);

    @Select("SELECT * FROM agent_workflow_binding "
            + "WHERE agent_id=#{agentId} AND workflow_id=#{workflowId} "
            + "ORDER BY id DESC LIMIT 1")
    AgentWorkflowBindingEntity selectAny(
            @Param("agentId") Long agentId,
            @Param("workflowId") Long workflowId);

    @Update("UPDATE agent_workflow_binding SET enabled=#{enabled}, "
            + "config_json=#{configJson,typeHandler=com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler}, "
            + "deleted_at=NULL, updated_at=CURRENT_TIMESTAMP WHERE id=#{id}")
    int revive(AgentWorkflowBindingEntity entity);

    @Update("UPDATE agent_workflow_binding SET deleted_at=CURRENT_TIMESTAMP, "
            + "updated_at=CURRENT_TIMESTAMP WHERE agent_id=#{agentId} "
            + "AND deleted_at IS NULL")
    int softDeleteByAgent(@Param("agentId") Long agentId);

    @Update("UPDATE agent_workflow_binding SET deleted_at=CURRENT_TIMESTAMP, "
            + "updated_at=CURRENT_TIMESTAMP WHERE id=#{bindId} "
            + "AND agent_id=#{agentId} AND deleted_at IS NULL")
    int softDeleteOne(
            @Param("agentId") Long agentId,
            @Param("bindId") Long bindId);
}
