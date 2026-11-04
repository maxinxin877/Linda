package com.minicoze.server.plugin.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.plugin.entity.PluginInvocationEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface PluginInvocationMapper extends BaseMapper<PluginInvocationEntity> {
}