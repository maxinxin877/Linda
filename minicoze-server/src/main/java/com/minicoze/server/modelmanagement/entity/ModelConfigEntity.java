package com.minicoze.server.modelmanagement.entity;

import java.io.Serializable;
import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 模型接入配置实体，对应表 model_config。
 *
 * <p>🔴 <b>本类绝不出现在接口出入参里</b>：它带 {@code apiKeyCipher} / {@code apiKeyIv} /
 * {@code apiKeyFingerprint}，直出即泄露。出参统一由 {@code ModelVoAssembler} 白名单映射。
 */
@TableName("model_config")
public class ModelConfigEntity implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String providerCode;

    private String name;

    private String modelName;

    private String modelType;

    private Integer embeddingDim;

    /**
     * 该 embedding 模型支持的向量维度档位（CSV，如 {@code 256,512,1024,2048}）。
     *
     * <p>为空表示只支持 {@link #embeddingDim} 这一档 —— 上游不支持可变维度时
     * 不能凭空造档位，建库页会据此限制用户选择。
     */
    private String embeddingDims;

    private String baseUrl;

    private String apiKeyCipher;

    private String apiKeyIv;

    private String apiKeyPrefix;

    private String apiKeyFingerprint;

    private LocalDateTime apiKeyUpdatedAt;

    private String status;

    private String remark;

    private Long createdBy;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    private LocalDateTime deletedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getProviderCode() {
        return providerCode;
    }

    public void setProviderCode(String providerCode) {
        this.providerCode = providerCode;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getModelName() {
        return modelName;
    }

    public void setModelName(String modelName) {
        this.modelName = modelName;
    }

    public String getModelType() {
        return modelType;
    }

    public void setModelType(String modelType) {
        this.modelType = modelType;
    }

    public Integer getEmbeddingDim() {
        return embeddingDim;
    }

    public void setEmbeddingDim(Integer embeddingDim) {
        this.embeddingDim = embeddingDim;
    }

    public String getEmbeddingDims() {
        return embeddingDims;
    }

    public void setEmbeddingDims(String embeddingDims) {
        this.embeddingDims = embeddingDims;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getApiKeyCipher() {
        return apiKeyCipher;
    }

    public void setApiKeyCipher(String apiKeyCipher) {
        this.apiKeyCipher = apiKeyCipher;
    }

    public String getApiKeyIv() {
        return apiKeyIv;
    }

    public void setApiKeyIv(String apiKeyIv) {
        this.apiKeyIv = apiKeyIv;
    }

    public String getApiKeyPrefix() {
        return apiKeyPrefix;
    }

    public void setApiKeyPrefix(String apiKeyPrefix) {
        this.apiKeyPrefix = apiKeyPrefix;
    }

    public String getApiKeyFingerprint() {
        return apiKeyFingerprint;
    }

    public void setApiKeyFingerprint(String apiKeyFingerprint) {
        this.apiKeyFingerprint = apiKeyFingerprint;
    }

    public LocalDateTime getApiKeyUpdatedAt() {
        return apiKeyUpdatedAt;
    }

    public void setApiKeyUpdatedAt(LocalDateTime apiKeyUpdatedAt) {
        this.apiKeyUpdatedAt = apiKeyUpdatedAt;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(Long createdBy) {
        this.createdBy = createdBy;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public LocalDateTime getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(LocalDateTime deletedAt) {
        this.deletedAt = deletedAt;
    }

    /** 是否启用 */
    public boolean active() {
        return "active".equals(status);
    }
}
