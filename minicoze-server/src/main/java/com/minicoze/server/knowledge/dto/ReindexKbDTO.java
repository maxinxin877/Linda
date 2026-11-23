package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 库级重建索引入参（reindex）。
 *
 * 三个字段是三个互不干涉的维度，刻意不合并成一个开关（口径见 ADR-KB2-07）：
 *
 * - {@code force} 只管向量：false = 只补缺向量或维度不符的切片；
 *   true = 先物理删除该库全部向量再逐文档重建；
 * - {@code chunkConfig} 只管切分：传了 = 按新策略重切；
 *   不传 = 不重切，沿用每个文档自己的配置快照
 *   （库级默认永远不能覆盖文档快照，否则存量文档会被静默换档）；
 * - {@code confirmOverwrite} 只管手工切片：重切路径下 READY 文档
 *   必须显式传 true，否则该文档逐条失败 44002。
 */
@Schema(description = "库级重建索引入参")
public record ReindexKbDTO(
        @Schema(description = "是否全量重建向量：false = 只补缺向量/维度不符的切片；"
                + "true = 先删该库全部向量再逐文档重建。缺省 false。")
        Boolean force,

        @Schema(description = "切片配置：传了 = 按新策略重切；不传 = 不重切，沿用各文档自己的配置快照")
        ChunkConfigDTO chunkConfig,

        @Schema(description = "是否确认覆盖手工编辑过的切片：重切路径下 READY 文档必须显式传 true，"
                + "否则逐条失败 44002。缺省 false。")
        Boolean confirmOverwrite) {
}
