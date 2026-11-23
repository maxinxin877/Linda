package com.minicoze.server.evaluation.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * api_eval_dataset 评测集。
 *
 * <p>评测集**不绑定智能体**：同一个集子可以拿去测不同智能体、不同提示词版本，
 * 智能体在发起实验时才选（与 Coze 老版一致）。
 *
 * <p>软删手写 {@code deleted_at}（不用 {@code @TableLogic}）：
 * 删集子要连带软删条目，但历史实验里的快照必须还能读出来。
 */
@TableName("api_eval_dataset")
public class EvalDataset {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    /** 归属用户；跨用户一律按不存在处理 */
    private Long userId;
    private String name;
    private String description;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime deletedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public LocalDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(LocalDateTime deletedAt) { this.deletedAt = deletedAt; }
}
