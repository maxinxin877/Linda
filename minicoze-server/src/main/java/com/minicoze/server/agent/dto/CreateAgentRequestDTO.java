package com.minicoze.server.agent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "创建 Agent 请求")
public record CreateAgentRequestDTO(
        @Schema(description = "Agent 名称", example = "公司制度助手")
        @NotBlank(message = "Agent 名称不能为空")
        @Size(max = 100, message = "Agent 名称不能超过 100 个字符")
        String name,

        @Schema(description = "Agent 描述", example = "回答公司制度相关问题")
        @Size(max = 500, message = "Agent 描述不能超过 500 个字符")
        String description,

        @Schema(description = "头像 URL")
        @Size(max = 500, message = "头像 URL 不能超过 500 个字符")
        String avatarUrl) {
}
