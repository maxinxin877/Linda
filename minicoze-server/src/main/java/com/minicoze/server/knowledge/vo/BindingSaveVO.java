package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 挂库保存结果（PUT / POST）。 */
@Schema(description = "挂库保存结果")
public record BindingSaveVO(
        @Schema(description = "Agent ID（字符串雪花）") String agentId,
        @Schema(description = "本次保存的绑定条数") int saved) {
}