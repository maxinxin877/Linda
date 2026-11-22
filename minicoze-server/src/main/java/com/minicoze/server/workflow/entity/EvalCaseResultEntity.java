package com.minicoze.server.workflow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.common.mybatis.JsonbNodeTypeHandler;
import com.minicoze.server.common.mybatis.JsonNodeTypeHandler;
import java.time.LocalDateTime;

/**
 * 单条用例的执行结果（eval_case_result）。
 *
 * workflow_run_id 是关键：评测里「通过了」只是个布尔值，争论时必须能点进那次真实运行，
 * 看节点流水和 token 消耗。所以这里存的是引用，不是快照。
 *
 * output 用 TEXT 存 JSON 字符串（与 workflow_run_node.input/output 同口径），
 * 避免 jsonb 对超长文本做校验时的额外开销。
 */
@TableName(value = "eval_case_result", autoResultMap = true)
public class EvalCaseResultEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long evalRunId;
    private Long caseId;
    private String caseName;
    private Long workflowRunId;
    private String traceId;
    private String status;
    private Boolean passed;
    private Integer durationMs;
    private Long totalTokens;
    // 列类型是 text，但内容仍是 JSON 字符串：前端直接当字符串展示，需要时再解析
    @TableField(typeHandler = JsonNodeTypeHandler.class)
    private JsonNode output;
    @TableField(typeHandler = JsonbNodeTypeHandler.class)
    private JsonNode scores;
    private String errorMessage;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getEvalRunId() { return evalRunId; }
    public void setEvalRunId(Long evalRunId) { this.evalRunId = evalRunId; }
    public Long getCaseId() { return caseId; }
    public void setCaseId(Long caseId) { this.caseId = caseId; }
    public String getCaseName() { return caseName; }
    public void setCaseName(String caseName) { this.caseName = caseName; }
    public Long getWorkflowRunId() { return workflowRunId; }
    public void setWorkflowRunId(Long workflowRunId) { this.workflowRunId = workflowRunId; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Boolean getPassed() { return passed; }
    public void setPassed(Boolean passed) { this.passed = passed; }
    public Integer getDurationMs() { return durationMs; }
    public void setDurationMs(Integer durationMs) { this.durationMs = durationMs; }
    public Long getTotalTokens() { return totalTokens; }
    public void setTotalTokens(Long totalTokens) { this.totalTokens = totalTokens; }
    public JsonNode getOutput() { return output; }
    public void setOutput(JsonNode output) { this.output = output; }
    public JsonNode getScores() { return scores; }
    public void setScores(JsonNode scores) { this.scores = scores; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
