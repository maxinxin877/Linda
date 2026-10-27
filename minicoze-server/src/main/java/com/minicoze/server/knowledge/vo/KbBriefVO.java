package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 知识库摘要：对话等模块组装上下文所需的最小信息集。
 *
 * <p>🔴 {@code id} 是 {@code Long}（雪花 ID 数值），不是字符串：
 * 这是进程内 Service 契约的出参，不走 HTTP 序列化，故不做字符串化。
 * 若调用方要把它序列化后发给前端，需自行转字符串，否则超出 JS 安全整数范围会丢精度
 * （本模块自己的对外 HTTP 接口用的就是字符串 id）。
 */
@Schema(description = "知识库摘要")
public record KbBriefVO(
        @Schema(description = "知识库 id（Long 数值）") Long id,
        @Schema(description = "知识库名称") String name,
        @Schema(description = "知识库描述") String description) {
}
