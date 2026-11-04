package com.minicoze.server.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * agent_kb_binding Agent 挂库关系（直绑 agent_id，无版本；解绑 = 软删）。
 *
 * <p>🔴 该表归 Agent 模块（核心 A）所有，RAG <b>只读</b>：本实体只用于检索时
 * 按 agent 过滤绑定库、复用绑定上的 topK / 阈值，写入一律走核心 A 的接口。
 */
@TableName("agent_kb_binding")
public class AgentKbBindingEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long agentId;
    private Long knowledgeBaseId;
    private Boolean enabled;
    private Integer topK;
    private BigDecimal scoreThreshold;
    private Long createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime deletedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }
    public Long getKnowledgeBaseId() { return knowledgeBaseId; }
    public void setKnowledgeBaseId(Long knowledgeBaseId) { this.knowledgeBaseId = knowledgeBaseId; }
    public Boolean getEnabled() { return enabled; }
    public void setEnabled(Boolean enabled) { this.enabled = enabled; }
    public Integer getTopK() { return topK; }
    public void setTopK(Integer topK) { this.topK = topK; }
    public BigDecimal getScoreThreshold() { return scoreThreshold; }
    public void setScoreThreshold(BigDecimal scoreThreshold) { this.scoreThreshold = scoreThreshold; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public LocalDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(LocalDateTime deletedAt) { this.deletedAt = deletedAt; }
}