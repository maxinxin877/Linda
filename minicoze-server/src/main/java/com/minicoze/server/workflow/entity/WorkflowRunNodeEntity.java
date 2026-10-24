package com.minicoze.server.workflow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDateTime;
/**
 * 工作流节点运行记录表（workflow_run_node）
 */
@TableName(value = "workflow_run_node", autoResultMap = true)
public class WorkflowRunNodeEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long runId;
    private String nodeId;
    private String nodeType;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode input;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode output;
    private String status;
    private Integer durationMs;
    private String errorMessage;
    private LocalDateTime startedAt;
    private LocalDateTime endedAt;

    // ===== getter / setter =====
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getRunId() { return runId; }
    public void setRunId(Long runId) { this.runId = runId; }
    public String getNodeId() { return nodeId; }
    public void setNodeId(String nodeId) { this.nodeId = nodeId; }
    public String getNodeType() { return nodeType; }
    public void setNodeType(String nodeType) { this.nodeType = nodeType; }
    public JsonNode getInput() { return input; }
    public void setInput(JsonNode input) { this.input = input; }
    public JsonNode getOutput() { return output; }
    public void setOutput(JsonNode output) { this.output = output; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Integer getDurationMs() { return durationMs; }
    public void setDurationMs(Integer durationMs) { this.durationMs = durationMs; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getEndedAt() { return endedAt; }
    public void setEndedAt(LocalDateTime endedAt) { this.endedAt = endedAt; }
}