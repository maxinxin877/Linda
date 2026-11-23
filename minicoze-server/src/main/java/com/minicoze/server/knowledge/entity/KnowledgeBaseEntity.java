package com.minicoze.server.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.minicoze.server.common.mybatis.JsonbTypeHandler;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * knowledge_base 知识库头。
 *
 * <p>软删手写 deleted_at / deleted_by（不用 @TableLogic）：需要保留删除人，
 * 且实体在级联清理等场景要读到已删行（如删库返回删除前快照）。
 */
@TableName(value = "knowledge_base", autoResultMap = true)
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
    /** 库级默认切片配置；NULL = 不设默认，新登记文档走全局默认档 */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Map<String, Object> chunkConfig;
    /**
     * 库级解析配置；NULL = 全关（存量库行为不变，无需 reparse）。
     *
     * <p>独立于 {@code chunkConfig}：后者是「切分算法参数」，这里是「内容清洗与向量输入策略」，
     * 两者的生效时机与重建索引语义不同，混在一个 JSONB 里会耦死。
     */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Map<String, Object> parseConfig;
    /** 混合检索权重：0 = 纯向量；NULL = 继承全局默认 0 */
    private BigDecimal hybridAlpha;
    /** 库级单文档命中上限：0 = 不限额；NULL = 继承全局默认（2） */
    private Integer maxHitsPerDocument;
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
    public Map<String, Object> getChunkConfig() { return chunkConfig; }
    public void setChunkConfig(Map<String, Object> chunkConfig) { this.chunkConfig = chunkConfig; }
    public Map<String, Object> getParseConfig() { return parseConfig; }
    public void setParseConfig(Map<String, Object> parseConfig) { this.parseConfig = parseConfig; }
    public BigDecimal getHybridAlpha() { return hybridAlpha; }
    public void setHybridAlpha(BigDecimal hybridAlpha) { this.hybridAlpha = hybridAlpha; }
    public Integer getMaxHitsPerDocument() { return maxHitsPerDocument; }
    public void setMaxHitsPerDocument(Integer maxHitsPerDocument) { this.maxHitsPerDocument = maxHitsPerDocument; }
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