package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 挂库视图。
 * management 模式含 kbName/status/deleted/invalidReason；runtime 模式仅轻量字段。
 */
@Schema(description = "Agent 挂库关系")
public record BindingVO(
        @Schema(description = "知识库 ID（字符串雪花）") String knowledgeBaseId,
        @Schema(description = "知识库名（management）") String kbName,
        @Schema(description = "是否启用") Boolean enabled,
        @Schema(description = "知识库状态（management）") String status,
        @Schema(description = "知识库是否已删除（management）") Boolean deleted,
        @Schema(description = "失效原因（management）：KNOWLEDGE_BASE_DELETED/KNOWLEDGE_BASE_DISABLED/KNOWLEDGE_BASE_NOT_FOUND") String invalidReason,
        @Schema(description = "该库检索 topK，null = 走默认") Integer topK,
        @Schema(description = "该库最小相似度，null = 走默认") BigDecimal scoreThreshold,
        @Schema(description = "绑定时间") LocalDateTime boundAt) {
}