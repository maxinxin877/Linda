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

        @Schema(description = "切片配置（一期只支持 default/500/50，可缺省）")
        @Valid ChunkConfigDTO chunkConfig) {

    /** 一期切片配置只支持 default / 500 / 50。 */
    @Schema(description = "切片配置")
    public record ChunkConfigDTO(
            @Schema(description = "策略，一期仅 default", example = "default")
            String strategy,
            @Schema(description = "切片大小（绝对字符），一期固定 500", example = "500")
            Integer chunkSize,
            @Schema(description = "重叠字符数，一期固定 50", example = "50")
            Integer overlap) {
    }
}