package com.minicoze.server.plugin.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDateTime;


@TableName(value = "plugin_invocation", autoResultMap = true)
public class PluginInvocationEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long pluginId;
    private Long agentId;
    private String traceId;
    private String toolCallId;
    private Long messageId;
    private String toolCode;
    private String status;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode argsSummary;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode outputSummary;

    private String errorSummary;
    private Integer durationMs;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;

    // ===== getter / setter =====
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getPluginId() { return pluginId; }
    public void setPluginId(Long pluginId) { this.pluginId = pluginId; }

    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }

    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }

    public String getToolCallId() { return toolCallId; }
    public void setToolCallId(String toolCallId) { this.toolCallId = toolCallId; }

    public Long getMessageId() { return messageId; }
    public void setMessageId(Long messageId) { this.messageId = messageId; }

    public String getToolCode() { return toolCode; }
    public void setToolCode(String toolCode) { this.toolCode = toolCode; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public JsonNode getArgsSummary() { return argsSummary; }
    public void setArgsSummary(JsonNode argsSummary) { this.argsSummary = argsSummary; }

    public JsonNode getOutputSummary() { return outputSummary; }
    public void setOutputSummary(JsonNode outputSummary) { this.outputSummary = outputSummary; }

    public String getErrorSummary() { return errorSummary; }
    public void setErrorSummary(String errorSummary) { this.errorSummary = errorSummary; }

    public Integer getDurationMs() { return durationMs; }
    public void setDurationMs(Integer durationMs) { this.durationMs = durationMs; }

    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }

    public LocalDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(LocalDateTime finishedAt) { this.finishedAt = finishedAt; }
}