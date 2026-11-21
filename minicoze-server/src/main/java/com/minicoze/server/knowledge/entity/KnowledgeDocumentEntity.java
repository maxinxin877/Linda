package com.minicoze.server.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.minicoze.server.common.mybatis.JsonbTypeHandler;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * knowledge_document 文档 + 异步状态机。
 *
 * <p>chunk_config 是**快照**：登记或 reparse 时把实际生效的切片配置写进来。
 * 存快照而不是实时继承库级默认，是因为切片是已经写死的历史事实 ——
 * 库级默认改了，存量文档不会自动变，要换策略必须显式 reparse。
 */
@TableName(value = "knowledge_document", autoResultMap = true)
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
    /** 切片配置快照：{strategy,chunkSize,overlap,boundary}；为空按全局默认档处理 */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Map<String, Object> chunkConfig;
    /**
     * 解析配置快照：{removeHeaderFooter,removePageNumbers,removeDuplicateBlocks,
     * tableDualVersion,contextEnhancement}；为空 = 全关。
     *
     * <p>同样是快照：改库级默认不会动存量文档，要换解析方式必须显式 reparse。
     */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Map<String, Object> parseConfig;
    private Integer pageCount;
    private Long parsedChars;
    /** PDF 实际解析策略（FAST/STANDARD/OCR/PRECISE）；非 PDF 为 null */
    private String parseStrategy;
    /** 解析耗时（毫秒，含检测与策略执行） */
    private Integer parseMs;
    /** 非致命解析提示（质量门/降级），一行一条 */
    private String parseWarnings;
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
    public Map<String, Object> getChunkConfig() { return chunkConfig; }
    public void setChunkConfig(Map<String, Object> chunkConfig) { this.chunkConfig = chunkConfig; }
    public Map<String, Object> getParseConfig() { return parseConfig; }
    public void setParseConfig(Map<String, Object> parseConfig) { this.parseConfig = parseConfig; }
    public Integer getPageCount() { return pageCount; }
    public void setPageCount(Integer pageCount) { this.pageCount = pageCount; }
    public Long getParsedChars() { return parsedChars; }
    public void setParsedChars(Long parsedChars) { this.parsedChars = parsedChars; }
    public String getParseStrategy() { return parseStrategy; }
    public void setParseStrategy(String parseStrategy) { this.parseStrategy = parseStrategy; }
    public Integer getParseMs() { return parseMs; }
    public void setParseMs(Integer parseMs) { this.parseMs = parseMs; }
    public String getParseWarnings() { return parseWarnings; }
    public void setParseWarnings(String parseWarnings) { this.parseWarnings = parseWarnings; }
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