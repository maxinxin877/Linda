package com.minicoze.server.conversation.vo;

import com.minicoze.server.conversation.entity.MessageAttachmentEntity;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 一条消息的附件摘要（出参用）。
 *
 * 为什么要单独出参而不是直接暴露实体：实体带 {@code visionFailed} 等内部状态，
 * 前端只关心「是什么文件、能不能显示」。这里只给渲染必需的四项。
 *
 * 只给 fileId 不给 fileUrl：URL 由前端拼 {@code /upload/files/{fileId}/raw}，
 * 免得把 OSS 裸地址（私有桶，直接访问会 403）漏到前端。
 */
@Schema(description = "消息附件")
public record MessageAttachmentVO(

        @Schema(description = "附件行 id", example = "2124466205564739586")
        Long id,

        @Schema(description = "文件 id，前端用它拼取图地址", example = "2124466205019480065")
        Long fileId,

        @Schema(description = "原始文件名", example = "sales.png")
        String fileName,

        @Schema(description = "IMAGE 走图片渲染；DOCUMENT 走文件卡片",
                allowableValues = {"IMAGE", "DOCUMENT"}, example = "IMAGE")
        String kind) {

    public static MessageAttachmentVO from(MessageAttachmentEntity e) {
        return new MessageAttachmentVO(e.getId(), e.getFileId(), e.getFileName(), e.getKind());
    }
}