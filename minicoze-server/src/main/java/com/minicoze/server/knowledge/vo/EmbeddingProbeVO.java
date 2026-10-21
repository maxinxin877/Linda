package com.minicoze.server.knowledge.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 2.17 Embedding 探活；不可达时 code 仍为 0，reachable=false。
 *
 * <p>{@code reachable} 由本 record 自行推导（listReachable && embedReachable && count>0），
 * 不由调用方传入 —— 免得各处算出互相矛盾的结果。
 */
@Schema(description = "Embedding 探活结果")
public record EmbeddingProbeVO(
        @Schema(description = "模型列表接口是否可达") boolean listReachable,
        @Schema(description = "委托 Embedding 接口是否可达") boolean embedReachable,
        @Schema(description = "可用 embedding 配置数量") int availableEmbeddingCount) {

    public EmbeddingProbeVO {
        // 计数为负没有意义，按 0 处理
        if (availableEmbeddingCount < 0) {
            availableEmbeddingCount = 0;
        }
    }

    @Schema(description = "整体是否可用 = listReachable && embedReachable && count > 0")
    @JsonProperty("reachable")
    public boolean reachable() {
        return listReachable && embedReachable && availableEmbeddingCount > 0;
    }
}
