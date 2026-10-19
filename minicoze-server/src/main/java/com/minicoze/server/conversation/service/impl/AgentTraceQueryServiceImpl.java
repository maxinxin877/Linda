package com.minicoze.server.conversation.service.impl;

import com.minicoze.server.conversation.entity.AgentTraceEntity;
import com.minicoze.server.conversation.mapper.AgentTraceMapper;
import com.minicoze.server.conversation.service.AgentTraceQueryService;
import com.minicoze.server.conversation.vo.AgentTracePrincipalVO;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.constant.TraceConstants;
import com.minicoze.server.common.exception.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link AgentTraceQueryService} 实现（方案 A）。
 *
 * <p>实现刻意保持<b>极薄</b>：一次主键等值查询 + 两次语义化拒绝。
 * 任何「顺手加的优化」（缓存、模糊匹配、按时间就近找一条）都会削弱方案 A 的安全前提，
 * 需要时请先回到 {@code docs/12} 重新评估。
 */
@Service
public class AgentTraceQueryServiceImpl implements AgentTraceQueryService {

    private static final Logger log = LoggerFactory.getLogger(AgentTraceQueryServiceImpl.class);

    private final AgentTraceMapper agentTraceMapper;

    public AgentTraceQueryServiceImpl(AgentTraceMapper agentTraceMapper) {
        this.agentTraceMapper = agentTraceMapper;
    }

    /**
     * {@inheritDoc}
     *
     * <p>四步：① 格式校验放最前（零成本，且伪造请求不落 DB）→ ② 主键反查
     * → ③ 查不到行按参数错误拒（不区分「不存在」与「已过期」，两者对 Python 处置相同）
     * → ④ {@code ABORTED} 按 40900拒，拒绝执行残留工具调用。
     */
    @Override
    @Transactional(readOnly = true, propagation = Propagation.SUPPORTS)
    public AgentTracePrincipalVO resolveByTraceId(String traceId) {
        String normalized = TraceIdContextHolder.normalizeOrNull(traceId);
        if (normalized == null) {
            log.warn("反查失败：traceId 格式非法。traceId={}", abbreviate(traceId));
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "X-Trace-Id 格式非法，应为 32 位小写 hex");
        }

        // 无任何附加条件，理由见 AgentTraceMapper 的 javadoc
        AgentTraceEntity entity = agentTraceMapper.selectIdentityByTraceId(normalized);

        if (entity == null) {
            log.warn("反查失败：agent_trace 无此 traceId 对应行。traceId={}", normalized);
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "traceId 不存在或已失效");
        }

        AgentTracePrincipalVO principal = AgentTracePrincipalVO.from(entity);

        // 方案 A 顺带拿到 status 的额外收益：用户点停止后 Python 可能仍在跑并回调执行工具，
        // 此时必须拒绝，否则会出现「用户已停止，Agent 还在改数据」
        if (principal.isAborted()) {
            log.warn("反查命中已中断的运行，拒绝执行内部回调。traceId={} userId={}",
                    normalized, principal.userId());
            throw new BusinessException(ErrorCode.CONVERSATION_DELETED,
                    "该次运行已被用户中断，拒绝执行后续工具调用");
        }

        log.debug("反查成功。traceId={} userId={} conversationId={} status={}",
                normalized, principal.userId(), principal.conversationId(), principal.status());
        return principal;
    }

    /** 截断超长值，避免被伪造的超长 header 撑爆日志 */
    private String abbreviate(String value) {
        if (value == null) {
            return "null";
        }
        return value.length() <= TraceConstants.MAX_LENGTH ? value : value.substring(0, TraceConstants.MAX_LENGTH) + "...";
    }

    /**
     * 只做格式判断、不生成也不兜底。
     * <p>刻意<b>不</b>复用 {@code TraceIdContext.resolve()}：那个是给「请求入口」用的
     * （缺失时兜底生成），而这里是「查一个已存在的运行」—— <b>缺失就是缺失</b>，
     * 凭空造一个去查必然查不到，还会在日志里留下误导性记录。
     */
    private static final class TraceIdContextHolder {
        private TraceIdContextHolder() {
        }

        static String normalizeOrNull(String raw) {
            if (raw == null || raw.isBlank()) {
                return null;
            }
            String trimmed = raw.trim();
            if (trimmed.length() > TraceConstants.MAX_LENGTH
                    || !TraceConstants.HEX32.matcher(trimmed).matches()) {
                return null;
            }
            return trimmed;
        }
    }
}
