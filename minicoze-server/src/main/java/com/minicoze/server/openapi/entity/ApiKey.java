package com.minicoze.server.openapi.entity;

import com.baomidou.mybatisplus.annotation.*;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * API Key 实体，对应表 {@code api_key}。
 *
 *  {@code id} 是雪花 ID、应用层生成（DDL 中该列无 default），
 * 必须用 {@link IdType#ASSIGN_ID}；写成 {@code AUTO} 会因拿不到自增值而插入失败。
 *
 *  {@code scope} 列是 JSONB，用 {@link JacksonTypeHandler} 映射成 {@link ApiKeyScope}；
 *  实体上必须带 {@code autoResultMap = true}，否则查询时不会走 TypeHandler，
 *  会把 jsonb 直接塞进对象导致类型转换异常。
 *
 *  明文永不进入本实体：库内只有 {@code key_hash}，明文只在创建 / 轮换响应里返回一次。
 */
@TableName(value = "api_key", autoResultMap = true)
public class ApiKey implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 雪花 ID，应用层生成
     */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /**
     * 所属用户，逻辑关联基础 A {@code user.id}，不建外键
     */
    private Long userId;

    /**
     * 用户起的名字，可重名，靠 id 区分
     */
    private String name;

    /**
     * 明文前 5 位，如 {@code sk-ab}，仅用于列表脱敏展示
     */
    private String keyPrefix;

    /**
     * SHA-256(明文 + 盐)，鉴权热路径 O(1) 命中
     */
    private String keyHash;

    /**
     * QPS 限流配额，限流拦截器读取
     */
    private Integer qpsLimit;

    /**
     * 日配额，按 api_call_log 当日 count 校验
     */
    private Integer dailyLimit;

    /**
     * active / revoked（终态不可逆）
     */
    private String status;

    /**
     * 最后一次鉴权通过时间，拦截器更新
     */
    private LocalDateTime lastUsedAt;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;

    /**
     * 撤销时间。 只由 revoke 写入，rotate 不写此列
     */
    private LocalDateTime revokedAt;

    /**
     * 创建接口的幂等键，24h 内去重
     */
    private String idempotencyKey;

    /**
     * 授权范围：可调用的智能体（agents）与工具（tools）。
     *
     * <p>agents = ["*"] 表示不限；存了具体 ID 则只有这把 Key 能调对应智能体。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private ApiKeyScope scope;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getKeyPrefix() {
        return keyPrefix;
    }

    public void setKeyPrefix(String keyPrefix) {
        this.keyPrefix = keyPrefix;
    }

    public String getKeyHash() {
        return keyHash;
    }

    public void setKeyHash(String keyHash) {
        this.keyHash = keyHash;
    }

    public Integer getQpsLimit() {
        return qpsLimit;
    }

    public void setQpsLimit(Integer qpsLimit) {
        this.qpsLimit = qpsLimit;
    }

    public Integer getDailyLimit() {
        return dailyLimit;
    }

    public void setDailyLimit(Integer dailyLimit) {
        this.dailyLimit = dailyLimit;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public LocalDateTime getLastUsedAt() {
        return lastUsedAt;
    }

    public void setLastUsedAt(LocalDateTime lastUsedAt) {
        this.lastUsedAt = lastUsedAt;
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

    public LocalDateTime getRevokedAt() {
        return revokedAt;
    }

    public void setRevokedAt(LocalDateTime revokedAt) {
        this.revokedAt = revokedAt;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public ApiKeyScope getScope() {
        return scope;
    }

    public void setScope(ApiKeyScope scope) {
        this.scope = scope;
    }
}
