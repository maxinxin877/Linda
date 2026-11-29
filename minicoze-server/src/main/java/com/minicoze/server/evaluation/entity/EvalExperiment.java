package com.minicoze.server.evaluation.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * api_eval_experiment 实验：一个评测集 × 一个智能体 × 若干评估器，异步执行。
 *
 * <p>状态机 {@code queued → running → succeeded / failed / partial}：
 * <ul>
 *   <li>{@code succeeded} 全部条目全部评估器都出分</li>
 *   <li>{@code partial} 部分条目执行失败，其余有分</li>
 *   <li>{@code failed} 全部条目都没出分</li>
 * </ul>
 *
 * <p>{@code datasetName / agentName} 是快照：源数据改名或删除后，
 * 历史实验仍能自解释，不必回表。
 */
@TableName("api_eval_experiment")
public class EvalExperiment {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long userId;
    private Long datasetId;
    private Long agentId;
    private Long publishedVersionId;
    private Long caseId;
    private String name;
    /** queued / running / succeeded / failed / partial */
    private String status;

    /** 快照 */
    private String datasetName;
    /** 快照 */
    private String agentName;
    /**
     * 发起时选中的评估器 ID，逗号分隔。
     *
     * <p>必须存下来：执行是异步的，等引擎开跑时评估器可能已被删除或改了配置，
     * 回表现查会跑出与用户预期不符的组合。
     */
    private String evaluatorIds;

    private Integer totalItems;
    private Integer scoredItems;
    private Integer failedItems;
    /** 归一化到 0~1 的平均分；无有效分数时为空 */
    private BigDecimal averageScore;

    private String errorMessage;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getDatasetId() { return datasetId; }
    public void setDatasetId(Long datasetId) { this.datasetId = datasetId; }
    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }
    public Long getPublishedVersionId() { return publishedVersionId; }
    public void setPublishedVersionId(Long publishedVersionId) { this.publishedVersionId = publishedVersionId; }
    public Long getCaseId() { return caseId; }
    public void setCaseId(Long caseId) { this.caseId = caseId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getDatasetName() { return datasetName; }
    public void setDatasetName(String datasetName) { this.datasetName = datasetName; }
    public String getAgentName() { return agentName; }
    public void setAgentName(String agentName) { this.agentName = agentName; }
    public String getEvaluatorIds() { return evaluatorIds; }
    public void setEvaluatorIds(String evaluatorIds) { this.evaluatorIds = evaluatorIds; }
    public Integer getTotalItems() { return totalItems; }
    public void setTotalItems(Integer totalItems) { this.totalItems = totalItems; }
    public Integer getScoredItems() { return scoredItems; }
    public void setScoredItems(Integer scoredItems) { this.scoredItems = scoredItems; }
    public Integer getFailedItems() { return failedItems; }
    public void setFailedItems(Integer failedItems) { this.failedItems = failedItems; }
    public BigDecimal getAverageScore() { return averageScore; }
    public void setAverageScore(BigDecimal averageScore) { this.averageScore = averageScore; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(LocalDateTime finishedAt) { this.finishedAt = finishedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
