package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 库级检索配置入参（独立端点，避免和「字段缺省 = 不改」的更新语义混淆）。
 *
 * <p>两个字段都可空：null = 清空该库的库级值，恢复继承全局默认。
 * 两个都传 null 等价于「完全继承全局默认」。
 */
@Schema(description = "库级检索配置入参（null = 恢复继承全局默认）")
public record UpdateKbRetrieveConfigDTO(
        @Schema(description = "库级默认召回条数（1~20）；null = 继承全局默认 5", example = "8")
        Integer topK,

        @Schema(description = "库级默认最小相似度（0~1）；null = 继承全局默认 0.35", example = "0.4")
        Double scoreThreshold,

        @Schema(description = "混合检索权重（0~1）；null = 继承全局默认 0（纯向量）", example = "0.3")
        Double hybridAlpha,

        @Schema(description = "单文档命中上限（0~50）：0 = 该库不限额；"
                + "null = 清空库级值，继承全局默认（per-doc-limit，默认 2）", example = "2")
        Integer maxHitsPerDocument) {
}
