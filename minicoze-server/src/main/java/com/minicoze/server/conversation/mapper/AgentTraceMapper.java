package com.minicoze.server.conversation.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.conversation.entity.AgentTraceEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/**
 * {@code agent_trace} 数据访问（核心 E）。
 *
 * <p>🔴 <b>禁止被其他模块直接引用</b>：跨模块只许调对方 Service 或走 HTTP，
 * 禁止引 Mapper / Entity / ServiceImpl。外部需要身份反查请调
 * {@link com.minicoze.server.conversation.service.AgentTraceQueryService}。
 */
@Mapper
public interface AgentTraceMapper extends BaseMapper<AgentTraceEntity> {

    /**
     * 按 traceId 反查身份与状态（方案 A 核心）。
     *
     * <p>SQL 刻意不附加任何条件：不加 {@code AND user_id = ?}（user_id 正是要查出来的东西）；
     * 不加 {@code AND deleted_at IS NULL}（{@code agent_trace} 是流水表，团队规范明确无软删列，
     * 加了直接 SQL 报错）。
     *
     * <p>🔴 <b>归属条件边界</b>：本方法只允许内部回调（{@code /internal/**}，已过
     * {@code X-Service-Token}）使用。对外的 {@code GET /api/traces/{traceId}} 绝不能复用它，
     * 必须另写带 {@code AND user_id = ?} 的查询 —— 否则登录用户改一下 URL 里的 traceId
     * 就能看别人的链路详情。
     *
     * @param traceId 32 位小写 hex
     * @return 命中返回单行，未命中返回 {@code null}
     */
    @Select("SELECT trace_id, conversation_id, agent_id, user_id, status "
            + "FROM agent_trace WHERE trace_id = #{traceId}")
    AgentTraceEntity selectIdentityByTraceId(String traceId);
}
