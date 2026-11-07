package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 2.10 删除文档的影响预览。
 *
 * <p>给前端删除确认弹窗用：告诉用户「删这一个文档会连带清掉什么」。
 *
 * <p>计数一律用 {@code Integer}：全局 Jackson 配置把 {@code Long} 序列化成字符串
 * （为雪花 ID 保精度），统计数字用 Integer 才能直接以 JSON number 下发。
 */
@Schema(description = "删除文档的影响预览")
public record DocImpactVO(
        @Schema(description = "文档 ID（字符串雪花）") String documentId,
        @Schema(description = "原始文件名") String documentName,
        @Schema(description = "所属知识库 ID（字符串雪花）") String kbId,
        @Schema(description = "所属知识库名") String kbName,
        @Schema(description = "将一并软删的切片数") Integer chunkCount,
        @Schema(description = "将一并物理删除的向量数") Integer vectorCount,
        @Schema(description = "仍启用着该库绑定的 Agent 数（0 表示无人依赖）") Integer boundAgentCount,
        @Schema(description = "文档当前状态") String status,
        @Schema(description = "是否存在失败原因（用于提示可重新解析）") Boolean failed) {
}
