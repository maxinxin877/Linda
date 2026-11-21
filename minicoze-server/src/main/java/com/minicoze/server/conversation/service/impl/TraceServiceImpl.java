package com.minicoze.server.conversation.service.impl;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.conversation.entity.AgentTraceEntity;
import com.minicoze.server.conversation.mapper.AgentTraceMapper;
import com.minicoze.server.conversation.service.TraceService;
import com.minicoze.server.conversation.vo.TraceVO;

/** {@link TraceService} 实现。 */
@Service
public class TraceServiceImpl implements TraceService {

    private final AgentTraceMapper agentTraceMapper;

    public TraceServiceImpl(AgentTraceMapper agentTraceMapper) {
        this.agentTraceMapper = agentTraceMapper;
    }

    @Override
    public TraceVO detail(String traceId, Long userId) {
        // 归属条件写进 SQL（user_id = ?），不匹配与不存在返回同一个 40400
        AgentTraceEntity e = agentTraceMapper.selectByTraceIdAndUser(traceId, userId);
        if (e == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return TraceVO.from(e);
    }

    @Override
    public List<TraceVO> page(Long userId, String status, Long conversationId, Long agentId,
                              int limit, long offset) {
        // 空串归一成 null：前端把未选中的下拉框传成空串很常见，
        // 空串 != null 会让 SQL 的 `IS NULL` 判断失效 → 条件变成 `status = ''` → 恒空集
        String st = (status == null || status.isBlank()) ? null : status.trim();
        return agentTraceMapper.selectTraceList(userId, st, conversationId, agentId, limit, offset)
                .stream().map(TraceVO::from).toList();
    }

    @Override
    public void initRunning(AgentTraceEntity entity) {
        // 主键冲突会抛 DuplicateKeyException，由调用方转 40901
        agentTraceMapper.insert(entity);
    }

    @Override
    public boolean finish(String traceId, String status,
                          Integer promptTokens, Integer completionTokens, Integer totalTokens,
                          Integer llmCallCount, Integer toolCallCount, Integer referenceCount,
                          Integer firstTokenMs, Integer durationMs,
                          Long modelId, String modelName,
                          String errorCode, String errorMessage) {
        // 老调用方不提供工具失败次数，落库为 null（与改造前一致）
        return finish(traceId, status, promptTokens, completionTokens, totalTokens,
                llmCallCount, toolCallCount, null, referenceCount, firstTokenMs, durationMs,
                modelId, modelName, errorCode, errorMessage);
    }

    @Override
    public boolean finish(String traceId, String status,
                          Integer promptTokens, Integer completionTokens, Integer totalTokens,
                          Integer llmCallCount, Integer toolCallCount, Integer toolFailedCount,
                          Integer referenceCount,
                          Integer firstTokenMs, Integer durationMs,
                          Long modelId, String modelName,
                          String errorCode, String errorMessage) {
        // 没带思考/结束原因的老调用方：reasoning 记 0、finish_reason 留 null
        // null 表示「未知」，填 stop 会把老数据伪装成「正常且未截断」
        return finish(traceId, status, promptTokens, completionTokens, totalTokens,
                llmCallCount, toolCallCount, toolFailedCount, referenceCount,
                firstTokenMs, durationMs,
                modelId, modelName, errorCode, errorMessage,
                0, null);
    }

    @Override
    public boolean finish(String traceId, String status,
                          Integer promptTokens, Integer completionTokens, Integer totalTokens,
                          Integer llmCallCount, Integer toolCallCount, Integer toolFailedCount,
                          Integer referenceCount,
                          Integer firstTokenMs, Integer durationMs,
                          Long modelId, String modelName,
                          String errorCode, String errorMessage,
                          Integer reasoningTokens, String finishReason) {
        // 老调用方不提供首响应时间：落 null 而不是拿 firstTokenMs 顶替。
        // 顶替会把「未知」伪装成「已知」，两类指标混成一个，统计就失去意义
        return finish(traceId, status, promptTokens, completionTokens, totalTokens,
                llmCallCount, toolCallCount, toolFailedCount, referenceCount,
                firstTokenMs, durationMs,
                modelId, modelName, errorCode, errorMessage,
                reasoningTokens, finishReason, null);
    }

    @Override
    public boolean finish(String traceId, String status,
                          Integer promptTokens, Integer completionTokens, Integer totalTokens,
                          Integer llmCallCount, Integer toolCallCount, Integer toolFailedCount,
                          Integer referenceCount,
                          Integer firstTokenMs, Integer durationMs,
                          Long modelId, String modelName,
                          String errorCode, String errorMessage,
                          Integer reasoningTokens, String finishReason,
                          Integer firstReasoningMs) {
        // 老调用方不提供压缩耗时：落 null（与历史数据同义），不填 0 ——
        // 0 的含义是「没触发压缩」，那是另一回事
        return finish(traceId, status, promptTokens, completionTokens, totalTokens,
                llmCallCount, toolCallCount, toolFailedCount, referenceCount,
                firstTokenMs, durationMs,
                modelId, modelName, errorCode, errorMessage,
                reasoningTokens, finishReason, firstReasoningMs, null);
    }

    @Override
    public boolean finish(String traceId, String status,
                          Integer promptTokens, Integer completionTokens, Integer totalTokens,
                          Integer llmCallCount, Integer toolCallCount, Integer toolFailedCount,
                          Integer referenceCount,
                          Integer firstTokenMs, Integer durationMs,
                          Long modelId, String modelName,
                          String errorCode, String errorMessage,
                          Integer reasoningTokens, String finishReason,
                          Integer firstReasoningMs, Integer compressCostMs) {
        // 老调用方不提供无 token 标记：落 null（COALESCE 会保留原值，
        // 而该列默认 false），不传 false —— 传 false 等于「断言有产出」，
        // 但调用方其实并不知情
        return finish(traceId, status, promptTokens, completionTokens, totalTokens,
                llmCallCount, toolCallCount, toolFailedCount, referenceCount,
                firstTokenMs, durationMs,
                modelId, modelName, errorCode, errorMessage,
                reasoningTokens, finishReason, firstReasoningMs, compressCostMs, null);
    }

    @Override
    public boolean finish(String traceId, String status,
                          Integer promptTokens, Integer completionTokens, Integer totalTokens,
                          Integer llmCallCount, Integer toolCallCount, Integer toolFailedCount,
                          Integer referenceCount,
                          Integer firstTokenMs, Integer durationMs,
                          Long modelId, String modelName,
                          String errorCode, String errorMessage,
                          Integer reasoningTokens, String finishReason,
                          Integer firstReasoningMs, Integer compressCostMs,
                          Boolean noToken) {
        return agentTraceMapper.finish(traceId, status, promptTokens, completionTokens, totalTokens,
                llmCallCount, toolCallCount, toolFailedCount, referenceCount,
                firstTokenMs, firstReasoningMs, durationMs,
                modelId, modelName, errorCode, errorMessage,
                reasoningTokens, finishReason, compressCostMs, noToken,
                LocalDateTime.now()) > 0;
    }

    @Override
    public boolean abort(String traceId, Long userId) {
        // 带 user_id：不能只凭 traceId 就让任何人中断他人的链路
        return agentTraceMapper.abort(traceId, userId, LocalDateTime.now()) > 0;
    }
}