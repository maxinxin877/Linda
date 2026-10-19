package com.minicoze.server.conversation.entity;

import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 消息表（15 字段）。<b>无 deleted_at</b>——流水表，团队规范明确流水表无软删列。
 *
 * <p>🔴 <b>seq 是排序的唯一依据</b>：一次发送要写三行（user → assistant 占位 → 流末 UPDATE），
 * 三步在几百毫秒内完成，TIMESTAMP 不写精度导致 created_at 极易撞时刻，
 * 用created_at 排序会乱序。详见 DDL 中的注释。
 */
@TableName("message")
public class MessageEntity {

    /** 雪花 ID */
    @TableId(type = IdType.INPUT)
    private Long id;

    /** 逻辑关联 conversation.id */
    private Long conversationId;

    /** 本次对话使用的 Agent 版本，对齐核心 A agent_version.id */
    private Long agentVersionId;

    /** USER / ASSISTANT / SYSTEM / TOOL */
    private String role;

    /** 只存聚合后的最终内容，SSE 增量严禁落库 */
    private String content;

    private String model;

    /** 扩展元信息（JSONB） */
    private String metadata;

    /** token 明细（JSONB） */
    private String tokenUsage;

    private String errorMessage;

    private LocalDateTime createdAt;

    /** 归属链路；user 消息可空 */
    private String traceId;

    /** 会话内序号，从 1 开始 */
    private Integer seq;

    /** STREAMING / COMPLETED / FAILED / ABORTED */
    private String status;

    /** assistant 生成耗时（毫秒） */
    private Integer latencyMs;

    /** assistant 首字耗时（毫秒） */
    private Integer ttftMs;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getConversationId() {
        return conversationId;
    }

    public void setConversationId(Long conversationId) {
        this.conversationId = conversationId;
    }

    public Long getAgentVersionId() {
        return agentVersionId;
    }

    public void setAgentVersionId(Long agentVersionId) {
        this.agentVersionId = agentVersionId;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public String getMetadata() {
        return metadata;
    }

    public void setMetadata(String metadata) {
        this.metadata = metadata;
    }

    public String getTokenUsage() {
        return tokenUsage;
    }

    public void setTokenUsage(String tokenUsage) {
        this.tokenUsage = tokenUsage;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public Integer getSeq() {
        return seq;
    }

    public void setSeq(Integer seq) {
        this.seq = seq;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getLatencyMs() {
        return latencyMs;
    }

    public void setLatencyMs(Integer latencyMs) {
        this.latencyMs = latencyMs;
    }

    public Integer getTtftMs() {
        return ttftMs;
    }

    public void setTtftMs(Integer ttftMs) {
        this.ttftMs = ttftMs;
    }
}