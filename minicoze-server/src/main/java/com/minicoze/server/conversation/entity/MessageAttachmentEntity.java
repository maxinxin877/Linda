package com.minicoze.server.conversation.entity;

import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 消息附件：用户在本轮对话上传的图片或文档。
 *
 * 无 deleted_at —— 与 message 一样是流水表，团队规范明确流水表无软删列。
 * 附件记录随消息生命周期走，消息不软删，附件也不软删。
 *
 * 为什么存 fileId 不存 url：url 可被伪造成任意地址，
 * 后端拿服务端凭据去读等于 SSRF。必须用 id 反查真实对象。
 */
@TableName("message_attachment")
public class MessageAttachmentEntity {

    @TableId(type = IdType.INPUT)
    private Long id;

    /** 逻辑关联 message.id */
    private Long messageId;

    /** 冗余的会话 id：按会话批量取附件时省一次 join */
    private Long conversationId;

    /** 逻辑关联 sys_file.id */
    private Long fileId;

    /** 用户上传时的原始文件名，展示与排查用 */
    private String fileName;

    /** IMAGE / DOCUMENT */
    private String kind;

    /** 图片的视觉描述；DOCUMENT 为 null */
    private String visionSummary;

    /** 视觉调用是否失败，用于区分「调用挂了」与「描述未被采纳」 */
    private Boolean visionFailed;

    /**
     * 文档提取正文（已按 token 预算截断）；IMAGE 为 null。
     *
     * 缓存而非每轮重解析：50 页 PDF 解析约 1~2 秒，对话每轮都要组装上下文，
     * 不缓存会把首字延迟翻倍。
     */
    private String docText;

    /** 截断前的原始字符数；未解析为 null */
    private Integer docChars;

    /** 正文是否因超预算被截断 —— 用户据此知道需要追问具体位置 */
    private Boolean docTruncated;

    private LocalDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getMessageId() {
        return messageId;
    }

    public void setMessageId(Long messageId) {
        this.messageId = messageId;
    }

    public Long getConversationId() {
        return conversationId;
    }

    public void setConversationId(Long conversationId) {
        this.conversationId = conversationId;
    }

    public Long getFileId() {
        return fileId;
    }

    public void setFileId(Long fileId) {
        this.fileId = fileId;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public String getKind() {
        return kind;
    }

    public void setKind(String kind) {
        this.kind = kind;
    }

    public String getVisionSummary() {
        return visionSummary;
    }

    public void setVisionSummary(String visionSummary) {
        this.visionSummary = visionSummary;
    }

    public Boolean getVisionFailed() {
        return visionFailed;
    }

    public void setVisionFailed(Boolean visionFailed) {
        this.visionFailed = visionFailed;
    }

    public String getDocText() {
        return docText;
    }

    public void setDocText(String docText) {
        this.docText = docText;
    }

    public Integer getDocChars() {
        return docChars;
    }

    public void setDocChars(Integer docChars) {
        this.docChars = docChars;
    }

    public Boolean getDocTruncated() {
        return docTruncated;
    }

    public void setDocTruncated(Boolean docTruncated) {
        this.docTruncated = docTruncated;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    /** 是否为图片（走视觉模型） */
    public boolean isImage() {
        return "IMAGE".equalsIgnoreCase(kind);
    }
}
