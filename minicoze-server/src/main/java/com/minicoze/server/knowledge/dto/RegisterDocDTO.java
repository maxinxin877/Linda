package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 2.6 登记文档入参。文件二进制不经本接口（基础B 先上传拿 fileId/fileUrl）。
 * RAG 只做最小防御：非空 + 扩展名白名单；大小/格式/OSS 校验归基础B。
 */
@Schema(description = "登记文档入参（二进制不经本接口）")
public record RegisterDocDTO(
        @Schema(description = "基础B /api/upload 返回的 fileId（字符串雪花）", example = "1900000000000000001")
        @NotBlank @Size(max = 64) String fileId,

        @Schema(description = "原始文件名（含扩展名）", example = "产品文档.pdf")
        @NotBlank @Size(max = 255) String fileName,

        @Schema(description = "OSS 完整访问 URL，Job 按它拉取文件", example = "https://bucket.oss-cn-hangzhou.aliyuncs.com/file/uuid.pdf")
        @NotBlank @Size(max = 1024) String fileUrl,

        @Schema(description = "切片配置；不传 = 继承库级默认，再不传 = 全局默认档")
        @Valid ChunkConfigDTO chunkConfig,

        @Schema(description = "解析配置；不传 = 继承库级默认，再不传 = 全关（与上线前一致）")
        @Valid ParseConfigDTO parseConfig) {

    /**
     * 不带解析配置的构造（兼容旧调用点）。
     *
     * <p>解析配置是后加的字段，缺省 = 不指定 = 走优先级链。
     */
    public RegisterDocDTO(String fileId, String fileName, String fileUrl, ChunkConfigDTO chunkConfig) {
        this(fileId, fileName, fileUrl, chunkConfig, null);
    }
}