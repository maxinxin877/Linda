package com.minicoze.server.workflow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.common.mybatis.JsonbNodeTypeHandler;
import java.time.LocalDateTime;

/**
 * 评测用例（eval_case）。
 *
 * input 是工作流入参，expect 是评分规则集合 —— 把两者都存 JSONB 而不是拆列，
 * 因为用例的形态天然会变（以后可能要加多轮对话、期望中间节点输出），
 * 每加一种断言就改表结构的话，评测功能永远追不上工作流本身。
 */
@TableName(value = "eval_case", autoResultMap = true)
public class EvalCaseEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long datasetId;
    private String name;
    @TableField(typeHandler = JsonbNodeTypeHandler.class)
    private JsonNode input;
    @TableField(typeHandler = JsonbNodeTypeHandler.class)
    private JsonNode expect;
    private String tags;
    private Boolean enabled;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getDatasetId() { return datasetId; }
    public void setDatasetId(Long datasetId) { this.datasetId = datasetId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public JsonNode getInput() { return input; }
    public void setInput(JsonNode input) { this.input = input; }
    public JsonNode getExpect() { return expect; }
    public void setExpect(JsonNode expect) { this.expect = expect; }
    public String getTags() { return tags; }
    public void setTags(String tags) { this.tags = tags; }
    public Boolean getEnabled() { return enabled; }
    public void setEnabled(Boolean enabled) { this.enabled = enabled; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
