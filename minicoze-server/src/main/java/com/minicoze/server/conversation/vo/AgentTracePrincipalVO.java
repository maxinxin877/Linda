package com.minicoze.server.conversation.vo;

import com.minicoze.server.common.constant.TraceStatus;
import com.minicoze.server.conversation.entity.AgentTraceEntity;

/**
 * 内部回调的执行主体（方案 A 反查结果）。
 *
 * 用 record 而非 Entity 暴露给业务层：Entity 归持久层，暴露会带上 {@code setUserId} 之类的
 * 写入能力——而反查出的 userId 是可信来源，一旦可被篡改，方案 A 的安全收益归零。
 *
 * @param userId         执行主体，来自 {@code agent_trace.user_id}，Python 无法影响
 * @param conversationId 所属会话 id，用于内部数据归属校验
 * @param status         运行状态，见 {@link #isAborted()}
 */
public record AgentTracePrincipalVO(Long userId, Long conversationId, String status) {

    /** 该次运行是否已被中断。命中时内部回调应拒绝执行残留工具调用 */
    public boolean isAborted() {
        return TraceStatus.ABORTED.equals(status);
    }

    /** 从实体转换。只搬运不计算，保证「业务看到的身份 = 数据库里的身份」 */
    public static AgentTracePrincipalVO from(AgentTraceEntity entity) {
        return new AgentTracePrincipalVO(
                entity.getUserId(),
                entity.getConversationId(),
                entity.getStatus());
    }
}
