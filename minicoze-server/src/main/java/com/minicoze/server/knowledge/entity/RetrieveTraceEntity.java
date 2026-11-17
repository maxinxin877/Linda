package com.minicoze.server.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** retrieve_trace 检索链路追踪（流水表，无软删列；trace_id 不唯一）。 */
@TableName("retrieve_trace")
public class RetrieveTraceEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    /** 严格 32 位小写 hex（来自 TraceIdContext） */
    private String traceId;
    /** 业务会话 ID，原样透存（DDL 是 VARCHAR(64)，不解析、不转数字） */
    private String conversationId;
    private String queryText;
    /** JSON 数组字符串，如 "[190001,190002]" */
    private String kbIds;
    /** JSON 数组字符串 */
    private String hitChunkIds;
    private Integer topK;
    private Float minScore;
    private Integer returnedCount;
    private Float top1Score;
    private Long agentId;
    private Integer latencyMs;
    private LocalDateTime createdAt;
    /** 本次检索生效的混合检索权重；null = 纯向量 */
    private BigDecimal hybridAlpha;
    /** 词法路候选数；null = 未执行词法路 */
    private Integer lexicalHits;
    /** 向量路候选数 */
    private Integer vectorHits;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public String getConversationId() { return conversationId; }
    public void setConversationId(String conversationId) { this.conversationId = conversationId; }
    public String getQueryText() { return queryText; }
    public void setQueryText(String queryText) { this.queryText = queryText; }
    public String getKbIds() { return kbIds; }
    public void setKbIds(String kbIds) { this.kbIds = kbIds; }
    public String getHitChunkIds() { return hitChunkIds; }
    public void setHitChunkIds(String hitChunkIds) { this.hitChunkIds = hitChunkIds; }
    public Integer getTopK() { return topK; }
    public void setTopK(Integer topK) { this.topK = topK; }
    public Float getMinScore() { return minScore; }
    public void setMinScore(Float minScore) { this.minScore = minScore; }
    public Integer getReturnedCount() { return returnedCount; }
    public void setReturnedCount(Integer returnedCount) { this.returnedCount = returnedCount; }
    public Float getTop1Score() { return top1Score; }
    public void setTop1Score(Float top1Score) { this.top1Score = top1Score; }
    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }
    public Integer getLatencyMs() { return latencyMs; }
    public void setLatencyMs(Integer latencyMs) { this.latencyMs = latencyMs; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public BigDecimal getHybridAlpha() { return hybridAlpha; }
    public void setHybridAlpha(BigDecimal hybridAlpha) { this.hybridAlpha = hybridAlpha; }
    public Integer getLexicalHits() { return lexicalHits; }
    public void setLexicalHits(Integer lexicalHits) { this.lexicalHits = lexicalHits; }
    public Integer getVectorHits() { return vectorHits; }
    public void setVectorHits(Integer vectorHits) { this.vectorHits = vectorHits; }
}