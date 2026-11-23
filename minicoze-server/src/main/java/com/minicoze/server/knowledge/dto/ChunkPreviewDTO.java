package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * 切分预览入参（D2′）。
 *
 * <p>只读、不落库：跑一遍「拉文件 → 解析 → 清洗 → 切分」，把切分会产出什么
 * 先给调用方看。配置快照链与 reparse 完全同语义（请求 > 文档快照 > 库级 > 全局），
 * 不传配置 = 沿用该文档当前快照，预览结果即「按现状重切会得到什么」。
 *
 * <p>默认值在 Service 侧收敛，DTO 不挂默认 —— 与 {@code ReindexKbDTO} 同一口径：
 * DTO 只声明契约，缺省语义写在实现里。
 */
@Schema(description = "切分预览入参")
public record ChunkPreviewDTO(
        @Schema(description = "切分配置；不传 = 沿用文档快照/库级/全局链路（与 reparse 同语义）")
        ChunkConfigDTO chunkConfig,

        @Schema(description = "解析配置；不传 = 沿用文档快照/库级/全关链路（与 reparse 同语义）")
        ParseConfigDTO parseConfig,

        @Schema(description = "返回块数上限，默认 200", example = "200")
        @Min(1) @Max(1000) Integer limit) {
}
