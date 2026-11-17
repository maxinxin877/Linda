package com.minicoze.server.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/** knowledge_chunk 切片文本。 */
@TableName("knowledge_chunk")
public class KnowledgeChunkEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long kbId;
    private Long documentId;
    private Integer chunkOrd;
    private String content;
    private Integer charCount;
    private Integer tokenCount;
    private Boolean enabled;
    /** 切片起始页（PDF 页码，从 1 开始）；非 PDF 为 NULL */
    private Integer pageStart;
    /** 切片结束页（PDF 页码，从 1 开始）；非 PDF 为 NULL */
    private Integer pageEnd;
    /**
     * 面向 embedding 的文本（表格双版本 / 上下文增强）；NULL = 回退 content。
     *
     * <p>与 content 分开的原因：content 是给人看的（必须是表格），embed_content 是给模型看的
     * （管道表格在向量空间里几乎没有语义，改成「表头：值」才召得回）。
     */
    private String embedContent;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime deletedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getKbId() { return kbId; }
    public void setKbId(Long kbId) { this.kbId = kbId; }
    public Long getDocumentId() { return documentId; }
    public void setDocumentId(Long documentId) { this.documentId = documentId; }
    public Integer getChunkOrd() { return chunkOrd; }
    public void setChunkOrd(Integer chunkOrd) { this.chunkOrd = chunkOrd; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public Integer getCharCount() { return charCount; }
    public void setCharCount(Integer charCount) { this.charCount = charCount; }
    public Integer getTokenCount() { return tokenCount; }
    public void setTokenCount(Integer tokenCount) { this.tokenCount = tokenCount; }
    public Boolean getEnabled() { return enabled; }
    public void setEnabled(Boolean enabled) { this.enabled = enabled; }
    public Integer getPageStart() { return pageStart; }
    public void setPageStart(Integer pageStart) { this.pageStart = pageStart; }
    public Integer getPageEnd() { return pageEnd; }
    public void setPageEnd(Integer pageEnd) { this.pageEnd = pageEnd; }
    public String getEmbedContent() { return embedContent; }
    public void setEmbedContent(String embedContent) { this.embedContent = embedContent; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public LocalDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(LocalDateTime deletedAt) { this.deletedAt = deletedAt; }
}