package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/**
 * 2.4 更新知识库入参：name / description / 图标。
 *
 * <p>embeddingModelId / embeddingModel / embeddingDim 三个字段仅用于「显式拒绝」：
 * 客户端一旦传了就报 40000（换模只能整库重建），不静默忽略。
 *
 * <p>库级检索参数不走这里：它的 null 语义是「清空库级值、恢复继承全局」，
 * 与本 DTO 的「null = 不改」冲突，故拆到独立端点
 * {@code PUT /knowledge-bases/{kbId}/retrieve-config}。
 */
@Schema(description = "更新知识库入参")
public record UpdateKbDTO(
        @Schema(description = "新库名，1~64 字符", example = "产品手册库-v2")
        @Size(min = 1, max = 64) String name,

        @Schema(description = "新描述")
        @Size(max = 2000) String description,

        @Schema(description = "图标类型：emoji / image", example = "emoji")
        String iconType,

        @Schema(description = "图标值：emoji 字符或图片 URL（http/https）", example = "📗")
        @Size(max = 512) String iconValue,

        @Schema(description = "禁止修改，传了即 40000", hidden = true)
        String embeddingModelId,

        @Schema(description = "禁止修改，传了即 40000", hidden = true)
        String embeddingModel,

        @Schema(description = "禁止修改，传了即 40000", hidden = true)
        Integer embeddingDim) {
}
