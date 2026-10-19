package com.minicoze.server.conversation.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 链路运行记录（{@code agent_trace}）—— <b>仅承载 traceId 反查身份所需的最小字段集</b>。
 *
 * <p>不是全量 25 字段：本类当前唯一用途是方案 A 的身份反查（见 {@code docs/12} §3.2），
 * 只 SELECT 主键 + 归属 + 状态四列。待核心 E 的 conversation / message 落库代码接入后，
 * 再按需补齐 token 计数、耗时、{@code metadata} 等字段。
 *
 * <p><b>表结构关键点</b>（核心 E 建，{@code V1.4}）：主键就是 {@code trace_id VARCHAR(32)}
 * 而非 id 列 → 反查走主键零额外索引；已含 {@code user_id} → 反查身份零 DDL 零 JOIN；
 * <b>无 {@code deleted_at}</b>（流水表，团队规范 §5）→ 反查<b>不要</b>加该条件。
 *
 * <p>⚠️ <b>包归属待拍板（Q5）</b>：团队报的基础 D 也要 {@code agent_trace} 持久层，
 * 且基础 D 的包尚未建立。当前按表名前缀放 {@code agent/}，
 * 若后续改判需整包搬迁，跨模块只调 Service 接口不受影响。
 *
 * @see com.minicoze.server.conversation.service.AgentTraceQueryService
 */
@TableName("agent_trace")
public class AgentTraceEntity {

    /** 主键：32 位小写 hex，即全链路 {@code X-Trace-Id} 的值 */
    @TableId(value = "trace_id", type = IdType.INPUT)
    private String traceId;

    private Long conversationId;

    private Long agentId;

    /** 会话归属用户 id —— <b>方案 A 反查的目标字段</b> */
    private Long userId;

    /** RUNNING / SUCCEEDED / FAILED / ABORTED / TIMEOUT */
    private String status;

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public Long getConversationId() {
        return conversationId;
    }

    public void setConversationId(Long conversationId) {
        this.conversationId = conversationId;
    }

    public Long getAgentId() {
        return agentId;
    }

    public void setAgentId(Long agentId) {
        this.agentId = agentId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
