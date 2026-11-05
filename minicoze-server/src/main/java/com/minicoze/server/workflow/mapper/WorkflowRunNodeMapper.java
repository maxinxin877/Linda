package com.minicoze.server.workflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.workflow.entity.WorkflowRunNodeEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface WorkflowRunNodeMapper extends BaseMapper<WorkflowRunNodeEntity> {
}