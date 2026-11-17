package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/**
 * 切片配置入参（库级默认 / 文档级覆盖共用一套字段）。
 *
 * 三个档位的参数约束不一样，校验在 {@code ChunkConfig.resolve} 里做：
 * - {@code default}：固定 500/50，边界固定字符窗；传别的值直接 40000；
 * - {@code markdown}：固定 500/50，边界固定句子；
 * - {@code custom}：大小、重叠、边界都可配。
 *
 * 收紧参数不是刁难：让「传了没生效」变成显式报错，比让它悄悄被忽略好。
 */
@Schema(description = "切片配置")
public record ChunkConfigDTO(
        @Schema(description = "切分策略：default / markdown / custom", example = "markdown")
        @Size(max = 32) String strategy,

        @Schema(description = "切片大小（绝对字符）；custom 档可配 100~4000，其余档固定 500", example = "800")
        Integer chunkSize,

        @Schema(description = "重叠字符数；custom 档可配 0~chunkSize/2，其余档固定 50", example = "80")
        Integer overlap,

        @Schema(description = "切片边界：char / sentence / paragraph；仅 custom 档可指定", example = "sentence")
        @Size(max = 32) String boundary) {
}
