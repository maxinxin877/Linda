package com.minicoze.server.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.knowledge.entity.AgentKbBindingEntity;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * agent_kb_binding 持久层（纯注解，无 XML）。
 *
 * <p>🔴 <b>只读</b>：该表由 Agent 模块（核心 A）拥有并负责写入，RAG 只消费不写。
 * 这里<b>不得</b>再出现 insert / update / 软删语句；绑定的新增与解绑统一走
 * 核心 A 的 {@code PUT /api/agents/{agentId}/knowledge-bases}。
 */
public interface AgentKbBindingMapper extends BaseMapper<AgentKbBindingEntity> {

    /** 该 Agent 当前有效绑定（未软删），按创建顺序 */
    @Select("SELECT * FROM agent_kb_binding WHERE agent_id = #{agentId} AND deleted_at IS NULL ORDER BY created_at ASC")
    List<AgentKbBindingEntity> selectActiveByAgent(@Param("agentId") Long agentId);
}
