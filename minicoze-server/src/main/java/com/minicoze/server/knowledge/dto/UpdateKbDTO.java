package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/**
 * 2.4 更新知识库入参：仅 name/description。
 *
 * <p>embeddingModelId / embeddingModel / embeddingDim 三个字段仅用于「显式拒绝」：
 * 客户端一旦传了就报 40000（换模只能整库重建），不静默忽略。
 */
@Schema(description = "更新知识库入参（仅名称/描述）")
public record UpdateKbDTO(
        @Schema(description = "新库名，1~64 字符", example = "产品手册库-v2")
        @Size(min = 1, max = 64) String name,

        @Schema(description = "新描述")
        @Size(max = 2000) String description,

        @Schema(description = "禁止修改，传了即 40000", hidden = true)
        String embeddingModelId,

        @Schema(description = "禁止修改，传了即 40000", hidden = true)
        String embeddingModel,

        @Schema(description = "禁止修改，传了即 40000", hidden = true)
        Integer embeddingDim) {
}