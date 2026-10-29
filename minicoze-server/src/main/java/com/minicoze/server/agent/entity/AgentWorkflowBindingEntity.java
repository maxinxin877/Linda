package com.minicoze.server.agent.entity;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import java.time.LocalDateTime;
import java.util.Map;

@TableName(value = "agent_workflow_binding", autoResultMap = true)
public class AgentWorkflowBindingEntity {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long agentId;
    private Long workflowId;
    private Long createdBy;
    private Boolean enabled;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> configJson;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime deletedAt;

    public Long getId() { return id; }
    public void setId(Long v) { id = v; }
    public Long getAgentId() { return agentId; }
    public void setAgentId(Long v) { agentId = v; }
    public Long getWorkflowId() { return workflowId; }
    public void setWorkflowId(Long v) { workflowId = v; }
    public Boolean getEnabled() { return enabled; }
    public void setEnabled(Boolean v) { enabled = v; }
    public Map<String, Object> getConfigJson() { return configJson; }
    public void setConfigJson(Map<String, Object> v) { configJson = v; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime v) { createdAt = v; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime v) { updatedAt = v; }
    public LocalDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(LocalDateTime v) { deletedAt = v; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long v) { createdBy = v; }
}
