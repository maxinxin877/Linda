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
        Double minScore,

        @Schema(description = "混合检索权重（0~1）；缺省 = 用库级配置（库级没配就是纯向量）",
                example = "0.3")
        Double hybridAlpha) {

    /** 不带 α 覆盖的构造（兼容旧调用点） */
    public RetrieveTestDTO(String query, Integer topK, Double minScore) {
        this(query, topK, minScore, null);
    }
}