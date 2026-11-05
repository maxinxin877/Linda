package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 编辑切片入参（切片写接口）。
 *
 * <p>🔴 内容改动后必须重算向量：向量与文本不一致时，检索会拿旧向量去比对新文本，
 * 表现为「改了但不生效」或「命中了不该命中的内容」。
 */
@Schema(description = "编辑切片入参")
public record UpdateChunkDTO(
        @Schema(description = "切片新内容", example = "商品支持 7 天无理由退货（修改后）。")
        @NotBlank @Size(max = 20000, message = "切片内容长度必须在 1~20000 字符之间")
        String content) {
}
