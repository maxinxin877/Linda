package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 新增切片入参（切片写接口）。
 *
 * <p>切片序号不在此指定：新增一律追加到文档末尾（chunk_ord = 历史最大 + 1），
 * 避免插入中间导致的序号重排与唯一索引冲突。
 */
@Schema(description = "新增切片入参")
public record CreateChunkDTO(
        @Schema(description = "切片内容", example = "商品支持 7 天无理由退货。")
        @NotBlank @Size(max = 20000, message = "切片内容长度必须在 1~20000 字符之间")
        String content,

        @Schema(description = "是否启用（缺省 true）。禁用的切片不参与检索召回", example = "true")
        Boolean enabled) {
}
