package com.minicoze.server.workflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.workflow.entity.WorkflowVersionEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface WorkflowVersionMapper extends BaseMapper<WorkflowVersionEntity> {
    @Select("SELECT version_no FROM workflow_version WHERE workflow_id=#{workflowId} "
            + "ORDER BY version_no DESC LIMIT 1")
    Integer selectLatestVersionNo(@Param("workflowId") Long workflowId);
}
