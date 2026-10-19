package com.minicoze.server.conversation.vo;

import com.minicoze.server.common.constant.TraceStatus;
import com.minicoze.server.conversation.entity.AgentTraceEntity;

/**
 * 内部回调的执行主体（方案 A反查结果）。
 *
 * <p>用 record 而非 Entity 暴露给业务层：Entity 归持久层，跨层暴露会让上层拿到
 * {@code setUserId} 之类的写入能力 —— 而反查出的 userId 是<b>可信来源</b>，
 * 一旦可被篡改，方案 A 的全部安全收益归零。同时收敛字段，业务层不需知道表里还有什么。
 *
 * @param userId <b>执行主体</b>，来自 {@code agent_trace.user_id}，Python 无法影响
 * @param conversationId 所属会话 id，用于内部数据归属校验
 * @param status 运行状态，见 {@link #isAborted()} 与 {@code TraceStatus}
 */
public record AgentTracePrincipalVO(Long userId, Long conversationId, String status) {

    /** 该次运行是否已被中断（用户点了停止）。
     *  命中时内部回调应拒绝执行残留工具调用，避免「用户已停止，Agent 还在改数据」。 */
    public boolean isAborted() {
        return TraceStatus.ABORTED.equals(status);
    }

    /** 从实体转换。<b>只搬运不计算</b>，保证「业务看到的身份 = 数据库里的身份」。 */
    public static AgentTracePrincipalVO from(AgentTraceEntity entity) {
        return new AgentTracePrincipalVO(
                entity.getUserId(),
                entity.getConversationId(),
                entity.getStatus());
    }
}
