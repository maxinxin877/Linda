package com.minicoze.server.plugin.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.common.mybatis.JsonNodeTypeHandler;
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

    @TableField(typeHandler = JsonNodeTypeHandler.class)
    private JsonNode argsSummary;

    @TableField(typeHandler = JsonNodeTypeHandler.class)
    private JsonNode outputSummary;

    private String errorSummary;
    private Integer durationMs;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;

    /**
     * 调用来源：agent / workflow / eval / manual / api / unknown。
     *
     * <p>同一张流水表被四种入口共用，没有这一列时只能靠 tool_call_id 前缀猜，
     * 猜错会把评测流量算进线上成功率。
     */
    private String callerSource;

    /**
     * 发起调用的登录用户；内部服务通道与调度线程没有用户身份，留空。
     *
     * <p>不建外键：流水是观测数据，用户注销后仍要能看历史；
     * 也不靠 trace 反查，因为 trace 会被保留策略清掉。
     */
    private Long callerUserId;

    /** 传输层重试次数，0 表示第一次就成功；重试过的调用耗时天然偏高。 */
    private Integer retryCount;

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

    public String getCallerSource() { return callerSource; }
    public void setCallerSource(String callerSource) { this.callerSource = callerSource; }

    public Long getCallerUserId() { return callerUserId; }
    public void setCallerUserId(Long callerUserId) { this.callerUserId = callerUserId; }

    public Integer getRetryCount() { return retryCount; }
    public void setRetryCount(Integer retryCount) { this.retryCount = retryCount; }
}
