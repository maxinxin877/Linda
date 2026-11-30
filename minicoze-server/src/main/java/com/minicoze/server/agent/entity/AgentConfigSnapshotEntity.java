package com.minicoze.server.agent.entity;

import java.time.LocalDateTime;
import java.util.Map;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.minicoze.server.common.mybatis.JsonbTypeHandler;

@TableName(value = "agent_config_snapshot", autoResultMap = true)
public class AgentConfigSnapshotEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long agentId;
    private Long agentVersionId;
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Map<String, Object> configJson;
    private String configHash;
    private Integer bindingSnapshotFormat;
    private Boolean bindingSnapshotComplete;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }
    public Long getAgentVersionId() { return agentVersionId; }
    public void setAgentVersionId(Long agentVersionId) { this.agentVersionId = agentVersionId; }
    public Map<String, Object> getConfigJson() { return configJson; }
    public void setConfigJson(Map<String, Object> configJson) { this.configJson = configJson; }
    public String getConfigHash() { return configHash; }
    public void setConfigHash(String configHash) { this.configHash = configHash; }
    public Integer getBindingSnapshotFormat() { return bindingSnapshotFormat; }
    public void setBindingSnapshotFormat(Integer bindingSnapshotFormat) { this.bindingSnapshotFormat = bindingSnapshotFormat; }
    public Boolean getBindingSnapshotComplete() { return bindingSnapshotComplete; }
    public void setBindingSnapshotComplete(Boolean bindingSnapshotComplete) { this.bindingSnapshotComplete = bindingSnapshotComplete; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
