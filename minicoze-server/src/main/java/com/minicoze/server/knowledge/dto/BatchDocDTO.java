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
        @NotEmpty @Size(max = 50) List<String> documentIds,
        /**
         * 是否确认覆盖手工编辑过的切片。
         *
         * 与单条 reparse 同一契约（ADR-KB2-04）：选中 READY 文档时必须为 true，
         * 否则这些文档逐条失败 44002。缺省 false —— 不替用户决定覆盖。
         */
        @Schema(description = "是否确认覆盖已就绪文档中手工编辑过的切片；"
                + "包含 READY 文档时必须为 true，否则这些文档逐条失败（44002）",
                example = "false")
        Boolean confirmOverwrite,

        @Schema(description = "本次重解析使用的切片配置；不传 = 各文档沿用原快照")
        ChunkConfigDTO chunkConfig,

        @Schema(description = "本次重解析使用的解析配置；不传 = 各文档沿用原快照")
        ParseConfigDTO parseConfig) {
}
