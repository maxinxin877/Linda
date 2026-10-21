package com.minicoze.server.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * knowledge_document 文档 + 异步状态机。
 *
 * <p>chunk_config 列（JSONB）不映射：一期恒用 DB 默认值
 * {"strategy":"default","chunkSize":500,"overlap":50}，避免 String -> JSONB 类型转换问题。
 */
@TableName("knowledge_document")
public class KnowledgeDocumentEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long kbId;
    /** 基础B fileId，仅备注列 */
    private Long fileAssetId;
    /** Job 拉取文件内容的地址 */
    private String fileUrl;
    private String originalName;
    /** pdf/md/txt/doc/docx */
    private String fileType;
    private Long fileSize;
    /** UPLOADED/PARSING/CHUNKING/EMBEDDING/READY/FAILED */
    private String status;
    private String failedReason;
    /** PARSING/CHUNKING/EMBEDDING */
    private String errorStage;
    private String fileHash;
    private Integer pageCount;
    private Long parsedChars;
    private Integer totalChunks;
    private Long totalChars;
    private Long createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime deletedAt;
    private Long deletedBy;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public Long getFileAssetId() { return fileAssetId; }
    public void setFileAssetId(Long fileAssetId) { this.fileAssetId = fileAssetId; }
    public String getFileUrl() { return fileUrl; }
    public void setFileUrl(String fileUrl) { this.fileUrl = fileUrl; }
    public String getOriginalName() { return originalName; }
    public void setOriginalName(String originalName) { this.originalName = originalName; }
    public String getFileType() { return fileType; }
    public void setFileType(String fileType) { this.fileType = fileType; }
    public Long getFileSize() { return fileSize; }
    public void setFileSize(Long fileSize) { this.fileSize = fileSize; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getFailedReason() { return failedReason; }
    public void setFailedReason(String failedReason) { this.failedReason = failedReason; }
    public String getErrorStage() { return errorStage; }
    public void setErrorStage(String errorStage) { this.errorStage = errorStage; }
    public String getFileHash() { return fileHash; }
    public void setFileHash(String fileHash) { this.fileHash = fileHash; }
    public Integer getPageCount() { return pageCount; }
    public void setPageCount(Integer pageCount) { this.pageCount = pageCount; }
    public Long getParsedChars() { return parsedChars; }
    public void setParsedChars(Long parsedChars) { this.parsedChars = parsedChars; }
    public Integer getTotalChunks() { return totalChunks; }
    public void setTotalChunks(Integer totalChunks) { this.totalChunks = totalChunks; }
    public Long getTotalChars() { return totalChars; }
    public void setTotalChars(Long totalChars) { this.totalChars = totalChars; }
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