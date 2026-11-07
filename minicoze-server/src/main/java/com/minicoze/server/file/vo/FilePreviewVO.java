package com.minicoze.server.file.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 文件预览结果（GET /upload/files/{id}/preview）。
 *
 * <p>⚠️ <b>本 VO 不做 owner 隔离</b>：当前 {@code sys_file.uploader_id} 全为空、
 * 上传接口也不记录上传者，文件列表本身就是全量共享的。预览端点按 fileId 拉取，
 * 并不比「下载直链」权限更宽（对象存储当前是公开读的）。
 *
 * <p>⚠️ <b>债务标记</b>：一旦对象存储桶转私有、或引入归属隔离，
 * 本端点<b>必须同步补归属校验</b>，否则会成为越权读取入口。
 * 届时应改为：先按 {@code id + owner} 查库，查不到 → 40400，再读字节。
 */
@Schema(description = "文件预览结果")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record FilePreviewVO(
        @Schema(description = "文件 ID") String fileId,
        @Schema(description = "文件名") String fileName,
        @Schema(description = "扩展名（小写，不含点）") String fileType,
        @Schema(description = "MIME 类型") String mimeType,
        @Schema(description = "文件大小（字节）") Long fileSize,
        @Schema(description = "预览类型：text=有正文，empty=解析成功但无文字层，binary=无法提取文本")
        String previewType,
        @Schema(description = "提取出的正文（previewType=text 时非空）") String text,
        @Schema(description = "PDF 页数（非 PDF 为 0）") Integer pageCount,
        @Schema(description = "正文字符数") Integer charCount,
        @Schema(description = "正文是否因超长被截断") Boolean truncated,
        @Schema(description = "说明（empty / binary / 截断时给出原因）") String reason) {

    /** 可提取正文的扩展名白名单 —— 与后端 DocumentTextParser 支持的类型一致 */
    public static final String PREVIEW_TYPE_TEXT = "text";
    /** 解析成功但没有文字层（扫描件 PDF / 图片型 PDF） */
    public static final String PREVIEW_TYPE_EMPTY = "empty";
    /** 无法提取文本（格式不支持 / 读取失败 / 解析失败） */
    public static final String PREVIEW_TYPE_BINARY = "binary";
}
