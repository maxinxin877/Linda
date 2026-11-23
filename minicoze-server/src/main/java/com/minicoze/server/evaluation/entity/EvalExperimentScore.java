package com.minicoze.server.evaluation.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * api_eval_experiment_score 得分：条目 × 评估器 的笛卡尔积，一条一行。
 *
 * <p>{@code evaluatorName / evaluatorType / scoreMin / scoreMax} 是评估器快照 ——
 * 评估器之后改名、改配置、被删除，历史报告仍能解释「这个分数是按什么标准打的」。
 *
 * <p>{@code status=failed} 表示该评估器对这一条执行出错（脚本异常、模型超时），
 * 不影响同一条目下的其他评估器。
 */
@TableName("api_eval_experiment_score")
public class EvalExperimentScore {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long experimentId;
    private Long experimentItemId;
    /** 原评估器 ID，仅溯源用 */
    private Long evaluatorId;
    /** scored / failed */
    private String status;

    private String evaluatorName;
    private String evaluatorType;
    /** 原始分（未归一化） */
    private BigDecimal score;
    private BigDecimal scoreMin;
    private BigDecimal scoreMax;
    private String reason;
    private String errorMessage;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getExperimentId() { return experimentId; }
    public void setExperimentId(Long experimentId) { this.experimentId = experimentId; }
    public Long getExperimentItemId() { return experimentItemId; }
    public void setExperimentItemId(Long experimentItemId) { this.experimentItemId = experimentItemId; }
    public Long getEvaluatorId() { return evaluatorId; }
    public void setEvaluatorId(Long evaluatorId) { this.evaluatorId = evaluatorId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getEvaluatorName() { return evaluatorName; }
    public void setEvaluatorName(String evaluatorName) { this.evaluatorName = evaluatorName; }
    public String getEvaluatorType() { return evaluatorType; }
    public void setEvaluatorType(String evaluatorType) { this.evaluatorType = evaluatorType; }
    public BigDecimal getScore() { return score; }
    public void setScore(BigDecimal score) { this.score = score; }
    public BigDecimal getScoreMin() { return scoreMin; }
    public void setScoreMin(BigDecimal scoreMin) { this.scoreMin = scoreMin; }
    public BigDecimal getScoreMax() { return scoreMax; }
    public void setScoreMax(BigDecimal scoreMax) { this.scoreMax = scoreMax; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
