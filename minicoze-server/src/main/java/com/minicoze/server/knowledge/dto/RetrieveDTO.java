package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * 2.12 内部检索入参（也用于 2.11 的字段复用）。
 * kbIds 与 agentId 至少传一个；空数组等同不传。
 */
@Schema(description = "检索入参")
public record RetrieveDTO(
        @Schema(description = "检索文本，1~2000 字符", example = "退货政策是什么")
        @NotBlank @Size(max = 2000) String query,

        @Schema(description = "知识库 ID 列表（字符串雪花），上限 50；空数组等同不传", example = "[\"1900000000000000001\"]")
        List<String> kbIds,

        @Schema(description = "本次检索 topK（1~20），缺省按绑定行 > 全局默认 5", example = "5")
        Integer topK,

        @Schema(description = "本次检索最小相似度（0~1），缺省按绑定行 > 全局默认 0.35", example = "0.35")
        Double minScore,

        @Schema(description = "对话所属 Agent ID（字符串雪花），传时按绑定库过滤并写 trace", example = "1900000000000000101")
        String agentId,

        @Schema(description = "业务会话 ID，原样透存（不解析、不转数字），最长 64 字符", example = "conv-8f2c1d90")
        @Size(max = 64) String conversationId) {
}