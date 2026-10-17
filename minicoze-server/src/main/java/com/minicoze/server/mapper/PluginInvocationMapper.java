package com.minicoze.server.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.entity.PluginInvocationEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface PluginInvocationMapper extends BaseMapper<PluginInvocationEntity> {
}