package com.minicoze.server.conversation.entity;

import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 链路运行记录（agent_trace），核心 E 建表 V1.4。
 *
 * 方案 A 身份反查依赖三个前提，改动前必读：
 * - 主键必须是 {@code trace_id VARCHAR(32)}，不能换成自增 id，反查走主键零额外索引
 * - 必须含 {@code user_id}：Python 回调只带 X-Trace-Id，userId 由此列反查
 * - 不要加 {@code deleted_at}（流水表，团队规范 §5）；真加了反查 SQL 必须同步去掉该条件
 *
 * @see com.minicoze.server.conversation.service.AgentTraceQueryService
 */
@TableName("agent_trace")
public class AgentTraceEntity {

    /** 主键：32 位小写 hex，即全链路 X-Trace-Id 的值（前端生成，Java 校验） */
    @TableId(value = "trace_id", type = IdType.INPUT)
    private String traceId;

    /** 逻辑关联 conversation.id，不建外键 */
    private Long conversationId;

    /** 逻辑关联核心 A agent.id */
    private Long agentId;

    /** 会话归属用户 id —— 方案 A 反查的目标字段，Python 无法影响 */
    private Long userId;

    /** 嵌套调用时使用，一期恒 null（保留列避免二期改表） */
    private String parentTraceId;

    /** 调用来源：WEB_UI / SDK_API / API_DEBUG */
    private String traceSource;

    /** RUNNING / SUCCEEDED / FAILED / ABORTED / TIMEOUT */
    private String status;

    /** 用户输入（超 4000 字截断） */
    private String inputText;

    /** 实际使用的模型；BIGINT 对齐基础 D 的 model_config.id */
    private Long modelId;

    private String modelName;

    private Integer promptTokens;
    private Integer completionTokens;
    private Integer totalTokens;
    private Integer llmCallCount;
    private Integer toolCallCount;
    /**
     * 工具失败次数。
     *
     * 与 toolCallCount 分开：后者只表示调用了几次，全失败时同样 > 0，
     * 单看它无法判断这轮是否健康。为 0 时前端不展示。
     */
    private Integer toolFailedCount;
    private Integer referenceCount;
    /**
     * 思考 token 数（推理模型）。与 completionTokens 分开记：
     * 推理模型把思考算进输出预算，合并后就分不清「正文被打断」还是「预算被思考吃光」。
     */
    private Integer reasoningTokens;
    /**
     * 结束原因：stop / length / tool_limit 等。
     * length 表示被 max_tokens 截断；NULL 表示历史数据没有该信息。
     */
    private String finishReason;

    /** 首字耗时（毫秒） */
    private Integer firstTokenMs;

    /**
     * 首个任意 token（含思维链）耗时（毫秒）。
     *
     * 与 {@link #firstTokenMs} 并列而非替代：前者是「答案开始输出」，
     * 这一项是「屏幕上有反应」。推理模型思考久但响应快时两者相差很大，
     * 只保留一个会把两种完全不同的体验混成同一个数字（见 docs/74 第三章）。
     */
    private Integer firstReasoningMs;

    /**
     * prepare 阶段耗时（毫秒）：请求线程内落库 + 持会话行锁的时间。
     *
     * 这段在 firstTokenMs / firstReasoningMs **之前**——它们从 Python 开始执行算起。
     * 两者相加才是用户从点击到看到反应的完整时长（见 docs/74 第四章 4.5）。
     */
    private Integer prepareCostMs;

    /**
     * 上下文压缩耗时（毫秒）。
     *
     * 0 表示本轮未触发压缩，null 表示历史数据未测量。这个区分不能省：
     * 把「没压缩」记成 null 会让人误以为「没测」。
     */
    private Integer compressCostMs;

    /**
     * 本轮是否**一个 token 都没产出**。
     *
     * 为 true 时 {@code firstTokenMs} 会被兜底成 durationMs，
     * 单看时间戳会误以为是「单 token 回答」。区分这两种情况只能靠本字段
     * （见 docs/75 问题四）。
     */
    private Boolean noToken;

    /** 总耗时（毫秒） */
    private Integer durationMs;

    private String errorCode;
    private String errorMessage;

    /** 编排快照。不存 tool_calls 等明细——那些在核心 F 自己的表里，避免重复落库 */
    private String metadata;

    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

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

    public String getParentTraceId() {
        return parentTraceId;
    }

    public void setParentTraceId(String parentTraceId) {
        this.parentTraceId = parentTraceId;
    }

    public String getTraceSource() {
        return traceSource;
    }

    public void setTraceSource(String traceSource) {
        this.traceSource = traceSource;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getInputText() {
        return inputText;
    }

    public void setInputText(String inputText) {
        this.inputText = inputText;
    }

    public Long getModelId() {
        return modelId;
    }

    public void setModelId(Long modelId) {
        this.modelId = modelId;
    }

    public String getModelName() {
        return modelName;
    }

    public void setModelName(String modelName) {
        this.modelName = modelName;
    }

    public Integer getPromptTokens() {
        return promptTokens;
    }

    public void setPromptTokens(Integer promptTokens) {
        this.promptTokens = promptTokens;
    }

    public Integer getCompletionTokens() {
        return completionTokens;
    }

    public void setCompletionTokens(Integer completionTokens) {
        this.completionTokens = completionTokens;
    }

    public Integer getTotalTokens() {
        return totalTokens;
    }

    public void setTotalTokens(Integer totalTokens) {
        this.totalTokens = totalTokens;
    }

    public Integer getLlmCallCount() {
        return llmCallCount;
    }

    public void setLlmCallCount(Integer llmCallCount) {
        this.llmCallCount = llmCallCount;
    }

    public Integer getToolCallCount() {
        return toolCallCount;
    }

    public void setToolCallCount(Integer toolCallCount) {
        this.toolCallCount = toolCallCount;
    }

    public Integer getToolFailedCount() {
        return toolFailedCount;
    }

    public void setToolFailedCount(Integer toolFailedCount) {
        this.toolFailedCount = toolFailedCount;
    }

    public Integer getReasoningTokens() {
        return reasoningTokens;
    }

    public void setReasoningTokens(Integer reasoningTokens) {
        this.reasoningTokens = reasoningTokens;
    }

    public String getFinishReason() {
        return finishReason;
    }

    public void setFinishReason(String finishReason) {
        this.finishReason = finishReason;
    }

    public Integer getReferenceCount() {
        return referenceCount;
    }

    public void setReferenceCount(Integer referenceCount) {
        this.referenceCount = referenceCount;
    }

    public Integer getFirstTokenMs() {
        return firstTokenMs;
    }

    public void setFirstTokenMs(Integer firstTokenMs) {
        this.firstTokenMs = firstTokenMs;
    }

    public Integer getFirstReasoningMs() {
        return firstReasoningMs;
    }

    public void setFirstReasoningMs(Integer firstReasoningMs) {
        this.firstReasoningMs = firstReasoningMs;
    }

    public Integer getPrepareCostMs() {
        return prepareCostMs;
    }

    public void setPrepareCostMs(Integer prepareCostMs) {
        this.prepareCostMs = prepareCostMs;
    }

    public Integer getCompressCostMs() {
        return compressCostMs;
    }

    public void setCompressCostMs(Integer compressCostMs) {
        this.compressCostMs = compressCostMs;
    }

    public Boolean getNoToken() {
        return noToken;
    }

    public void setNoToken(Boolean noToken) {
        this.noToken = noToken;
    }

    public Integer getDurationMs() {
        return durationMs;
    }

    public void setDurationMs(Integer durationMs) {
        this.durationMs = durationMs;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public String getMetadata() {
        return metadata;
    }

    public void setMetadata(String metadata) {
        this.metadata = metadata;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(LocalDateTime startedAt) {
        this.startedAt = startedAt;
    }

    public LocalDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(LocalDateTime finishedAt) {
        this.finishedAt = finishedAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
