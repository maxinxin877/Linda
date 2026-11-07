package com.minicoze.server.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * knowledge_base 知识库头。
 *
 * <p>软删手写 deleted_at / deleted_by（不用 @TableLogic）：需要保留删除人，
 * 且实体在级联清理等场景要读到已删行（如删库返回删除前快照）。
 */
@TableName("knowledge_base")
public class KnowledgeBaseEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private String name;
    private String description;
    /** modelName 快照 */
    private String embeddingModel;
    /** 建库时冻结的维度 */
    private Integer embeddingDim;
    /** 引用 model_config.id；NULL = 存量只读库 */
    private Long embeddingModelId;
    /** ACTIVE / DISABLED */
    private String status;
    /** 仅原子 UPDATE 维护 */
    private Integer documentCount;
    /** 库级默认召回条数；NULL = 继承全局默认 5 */
    private Integer defaultTopK;
    /** 库级默认最小相似度；NULL = 继承全局默认 0.35 */
    private BigDecimal defaultScoreThreshold;
    /** emoji / image */
    private String iconType;
    /** emoji 字符或图片 URL */
    private String iconValue;
    private Long createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime deletedAt;
    private Long deletedBy;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getEmbeddingModel() { return embeddingModel; }
    public void setEmbeddingModel(String embeddingModel) { this.embeddingModel = embeddingModel; }
    public Integer getEmbeddingDim() { return embeddingDim; }
    public void setEmbeddingDim(Integer embeddingDim) { this.embeddingDim = embeddingDim; }
    public Long getEmbeddingModelId() { return embeddingModelId; }
    public void setEmbeddingModelId(Long embeddingModelId) { this.embeddingModelId = embeddingModelId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Integer getDocumentCount() { return documentCount; }
    public void setDocumentCount(Integer documentCount) { this.documentCount = documentCount; }
    public Integer getDefaultTopK() { return defaultTopK; }
    public void setDefaultTopK(Integer defaultTopK) { this.defaultTopK = defaultTopK; }
    public BigDecimal getDefaultScoreThreshold() { return defaultScoreThreshold; }
    public void setDefaultScoreThreshold(BigDecimal defaultScoreThreshold) { this.defaultScoreThreshold = defaultScoreThreshold; }
    public String getIconType() { return iconType; }
    public void setIconType(String iconType) { this.iconType = iconType; }
    public String getIconValue() { return iconValue; }
    public void setIconValue(String iconValue) { this.iconValue = iconValue; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public LocalDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(LocalDateTime deletedAt) { this.deletedAt = deletedAt; }
    public Long getDeletedBy() { return deletedBy; }
    public void setDeletedBy(Long deletedBy) { this.deletedBy = deletedBy; }
}