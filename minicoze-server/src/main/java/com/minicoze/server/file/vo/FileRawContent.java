package com.minicoze.server.file.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 文件原始内容（GET /upload/files/{id}/raw 的非字节部分）。
 *
 * <p>字节本身不进 VO —— 由 Controller 用流式响应直接吐给浏览器，
 * 避免把大文件在内存里落一整份。
 */
@Schema(description = "文件原始内容")
public class FileRawContent {

    @Schema(description = "文件 ID")
    private String fileId;

    @Schema(description = "文件名")
    private String fileName;

    @Schema(description = "扩展名（小写，不含点）")
    private String fileType;

    @Schema(description = "响应 Content-Type")
    private String contentType;

    @Schema(description = "文件大小（字节）")
    private Long contentLength;

    @Schema(description = "是否可内嵌渲染（true=inline，false=attachment 走下载）")
    private boolean inline;

    public String getFileId() {
        return fileId;
    }

    public void setFileId(String fileId) {
        this.fileId = fileId;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public String getFileType() {
        return fileType;
    }

    public void setFileType(String fileType) {
        this.fileType = fileType;
    }

    public String getContentType() {
        return contentType;
    }

    public void setContentType(String contentType) {
        this.contentType = contentType;
    }

    public Long getContentLength() {
        return contentLength;
    }

    public void setContentLength(Long contentLength) {
        this.contentLength = contentLength;
    }

    public boolean isInline() {
        return inline;
    }

    public void setInline(boolean inline) {
        this.inline = inline;
    }
}
