package com.minicoze.server.file.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.minicoze.server.file.entity.FileEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 文件列表出参。
 *
 * <p>为什么不直接返回 {@code FileEntity}：改造前 Controller 返回的是实体本身，
 * 以后给实体加任何内部字段（比如存储桶、内部标记）都会自动泄露给前端。
 * VO 是前后端契约的冻结面，实体是内部结构，两者不该是同一个类。
 */
@Schema(description = "文件信息")
public record FileVO(
        @Schema(description = "文件 ID（字符串雪花）")
        @JsonSerialize(using = ToStringSerializer.class) String id,

        @Schema(description = "原始文件名") String fileName,

        @Schema(description = "OSS 访问地址") String fileUrl,

        @Schema(description = "文件大小（字节）") Long fileSize,

        @Schema(description = "上传通道：file / image / avatar") String fileType,

        @Schema(description = "MIME 类型") String mimeType,

        @Schema(description = "创建时间，ISO-8601 秒精度") String createdAt) {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    public static FileVO of(FileEntity entity) {
        return new FileVO(
                entity.getId() == null ? null : String.valueOf(entity.getId()),
                entity.getFileName(),
                entity.getFileUrl(),
                entity.getFileSize(),
                entity.getFileType(),
                entity.getMimeType(),
                entity.getCreatedAt() == null ? null : TS.format(entity.getCreatedAt()));
    }
}
