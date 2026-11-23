package com.minicoze.server.plugin.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.plugin.entity.PluginEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface PluginMapper extends BaseMapper<PluginEntity> {

    /**
     * 统计仍活着（未软删）的 Agent-插件绑定条数，删除插件前用来判断「有没有人在用」。
     *
     * 为什么不注入 agent 包的 AgentPluginBindingMapper：跨模块只走对方的 Service 接口，
     * 直接引用别人的 Mapper，插件包就会被 agent 包的重命名绑住。
     * 这条只读 COUNT 不取回实体，代价最小。
     */
    @Select("SELECT COUNT(1) FROM agent_plugin_binding "
            + "WHERE plugin_id = #{pluginId} AND deleted_at IS NULL")
    long countAliveAgentBindings(@Param("pluginId") Long pluginId);
}
