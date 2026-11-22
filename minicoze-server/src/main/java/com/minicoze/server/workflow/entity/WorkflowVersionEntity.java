package com.minicoze.server.workflow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.common.mybatis.JsonNodeTypeHandler;
import com.minicoze.server.common.mybatis.JsonbNodeTypeHandler;
import java.time.LocalDateTime;

/**
 * 工作流发布快照（workflow_version）。
 *
 * 记录是只读的：发布后不允许改，要改只能发新版本。这样「线上跑的是哪份画布」
 * 永远可以从库里查出来，而不是靠草稿回放猜测。
 */
@TableName(value = "workflow_version", autoResultMap = true)
public class WorkflowVersionEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long workflowId;
    private Integer versionNo;
    @TableField(typeHandler = JsonNodeTypeHandler.class)
    private JsonNode definition;
    @TableField(typeHandler = JsonbNodeTypeHandler.class)
    private JsonNode inputSchema;
    private String publishNote;
    private Long publishedBy;
    private LocalDateTime publishedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getWorkflowId() { return workflowId; }
    public void setWorkflowId(Long workflowId) { this.workflowId = workflowId; }
    public Integer getVersionNo() { return versionNo; }
    public void setVersionNo(Integer versionNo) { this.versionNo = versionNo; }
    public JsonNode getDefinition() { return definition; }
    public void setDefinition(JsonNode definition) { this.definition = definition; }
    public JsonNode getInputSchema() { return inputSchema; }
    public void setInputSchema(JsonNode inputSchema) { this.inputSchema = inputSchema; }
    public String getPublishNote() { return publishNote; }
    public void setPublishNote(String publishNote) { this.publishNote = publishNote; }
    public Long getPublishedBy() { return publishedBy; }
    public void setPublishedBy(Long publishedBy) { this.publishedBy = publishedBy; }
    public LocalDateTime getPublishedAt() { return publishedAt; }
    public void setPublishedAt(LocalDateTime publishedAt) { this.publishedAt = publishedAt; }
}
