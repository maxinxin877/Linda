package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 2.11 文档批量操作入参（批量删除 / 批量重新解析）。 */
@Schema(description = "文档批量操作入参")
public record BatchDocDTO(
        @Schema(description = "文档 ID 列表（字符串雪花），单次最多 50 个；必须全部属于同一知识库",
                example = "[\"2118919716148027394\",\"2118919716148027395\"]")
        @NotEmpty @Size(max = 50) List<String> documentIds) {
}
