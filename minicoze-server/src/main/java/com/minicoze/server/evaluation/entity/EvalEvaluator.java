package com.minicoze.server.evaluation.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.minicoze.server.common.mybatis.JsonbTypeHandler;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * api_eval_evaluator 评估器：给智能体的回答打分。
 *
 * <p>{@code config} 是 JSONB，结构随 {@code type} 变化：
 * <ul>
 *   <li>{@code model} → {@code {modelId, prompt, scoreRange:{min,max}}}</li>
 *   <li>{@code code}  → {@code {language, code, scoreRange:{min,max}}}</li>
 * </ul>
 * 列表接口刻意不返回这一列（正文长，且代码/提示词只在编辑时要看）。
 */
@TableName(value = "api_eval_evaluator", autoResultMap = true)
public class EvalEvaluator {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long userId;
    private String name;
    /** model / code */
    private String type;
    private String description;
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Map<String, Object> config;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime deletedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Map<String, Object> getConfig() { return config; }
    public void setConfig(Map<String, Object> config) { this.config = config; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public LocalDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(LocalDateTime deletedAt) { this.deletedAt = deletedAt; }
}
