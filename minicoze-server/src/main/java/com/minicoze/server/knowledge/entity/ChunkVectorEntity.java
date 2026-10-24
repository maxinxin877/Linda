package com.minicoze.server.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * chunk_vector 向量表。
 *
 * <p>embedding 列（不限维度的 vector）刻意不映射：写入一律走
 * ChunkVectorMapper#insertIgnore 的 CAST(#{embedding} AS vector)，读侧不返回向量。
 * dim 列同样不映射：只随写入语句落库，供检索侧做维度过滤与 ANN 索引匹配。
 */
@TableName("chunk_vector")
public class ChunkVectorEntity {

    @TableId(type = IdType.INPUT)
    private Long chunkId;
    private LocalDateTime createdAt;

    public Long getChunkId() { return chunkId; }
    public void setChunkId(Long chunkId) { this.chunkId = chunkId; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}