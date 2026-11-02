package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 2.11 检索测试入参（仅本库，无 agent/绑定）。 */
@Schema(description = "检索测试入参")
public record RetrieveTestDTO(
        @Schema(description = "检索文本，1~2000 字符", example = "退货政策是什么")
        @NotBlank @Size(max = 2000) String query,

        @Schema(description = "topK（1~20），缺省 5", example = "5")
        Integer topK,

        @Schema(description = "最小相似度（0~1），缺省 0.35", example = "0.35")
        Double minScore) {
}