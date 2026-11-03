package com.minicoze.server.knowledge.mapper;

import com.minicoze.server.knowledge.entity.AgentKbBindingEntity;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * agent_kb_binding 持久层（纯注解，无 XML）。
 *
 * <p>🔴 <b>只读</b>：该表由 Agent 模块（核心 A）拥有并负责写入，RAG 只消费不写。
 * 绑定的新增与解绑统一走核心 A 的 {@code PUT /api/agents/{agentId}/knowledge-bases}。
 *
 * <p>本接口<b>刻意不继承 {@code BaseMapper}</b>：BaseMapper 自带 insert / updateById /
 * deleteById 等写方法，继承了就等于把这张表的写入口重新递回 RAG 手里 ——
 * 注释里写「不得写」挡不住别人注入之后调用。去掉继承后，编译期本接口就不存在任何写方法。
 *
 * <p>类名带 {@code Read} 后缀：Agent 模块（核心 A）也有一个 {@code AgentKbBindingMapper}，
 * MyBatis 按简单类名生成 bean 名，同名会导致启动期 bean 定义冲突。
 */
public interface AgentKbBindingReadMapper {

    /** 该 Agent 当前有效绑定（未软删），按创建顺序 */
    @Select("SELECT * FROM agent_kb_binding WHERE agent_id = #{agentId} AND deleted_at IS NULL ORDER BY created_at ASC")
    List<AgentKbBindingEntity> selectActiveByAgent(@Param("agentId") Long agentId);
}
