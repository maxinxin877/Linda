package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 单个 Embedding 模型的探活结果。
 *
 * <p>与 {@link EmbeddingProbeVO} 的区别：那个是「整体向量服务能不能用」，
 * 这个是「某个具体模型能不能用」。建库页的模型下拉要按模型展示可达性，
 * 否则用户只能建完库才发现选的这个模型不通。
 *
 * <p>⚠️ 探活失败同样 {@code code=0}：探活是「查询状态」而不是「请求出错」，
 * 上游不可达是数据不是异常。
 */
@Schema(description = "单个 Embedding 模型探活结果")
public record ModelEmbeddingProbeVO(
        @Schema(description = "模型配置 ID") String modelConfigId,
        @Schema(description = "模型名称") String modelName,
        @Schema(description = "探活使用的向量维度") Integer dim,
        @Schema(description = "该模型是否可达（真的发了一次 embed 请求）") boolean reachable,
        @Schema(description = "失败原因；可达时为 null") String reason) {
}
