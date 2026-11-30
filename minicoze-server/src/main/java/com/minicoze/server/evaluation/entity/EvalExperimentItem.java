package com.minicoze.server.evaluation.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * api_eval_experiment_item 实验逐条结果。
 *
 * <p>{@code input / expectedOutput} 是条目快照：原条目被删后，
 * 历史实验仍能展示当时测的是什么。
 *
 * <p>{@code status} 只反映**智能体调用**是否成功：
 * {@code scored} = 拿到回答；{@code failed} = 超时/上游失败，此时 {@code errorCode} 有值。
 * 评估器自己的报错记在 {@link EvalExperimentScore#getStatus()} 上，两层不要混。
 */
@TableName("api_eval_experiment_item")
public class EvalExperimentItem {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long experimentId;
    /** 来源条目 ID，仅溯源用 */
    private Long itemId;
    private String input;
    private String expectedOutput;
    private String actualOutput;
    /** scored / failed */
    private String status;
    private Integer durationMs;
    private Integer tokens;
    private String traceId;
    private String errorCode;
    private String errorMessage;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getExperimentId() { return experimentId; }
    public void setExperimentId(Long experimentId) { this.experimentId = experimentId; }
    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }
    public String getInput() { return input; }
    public void setInput(String input) { this.input = input; }
    public String getExpectedOutput() { return expectedOutput; }
    public void setExpectedOutput(String expectedOutput) { this.expectedOutput = expectedOutput; }
    public String getActualOutput() { return actualOutput; }
    public void setActualOutput(String actualOutput) { this.actualOutput = actualOutput; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Integer getDurationMs() { return durationMs; }
    public void setDurationMs(Integer durationMs) { this.durationMs = durationMs; }
    public Integer getTokens() { return tokens; }
    public void setTokens(Integer tokens) { this.tokens = tokens; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
