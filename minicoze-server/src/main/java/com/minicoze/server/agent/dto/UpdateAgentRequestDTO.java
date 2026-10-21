package com.minicoze.server.agent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "更新 Agent 基础信息请求")
public record UpdateAgentRequestDTO(
        @NotNull(message = "revision 不能为空") Long revision,
        @NotBlank(message = "Agent 名称不能为空")
        @Size(max = 100, message = "Agent 名称不能超过 100 个字符") String name,
        @Size(max = 500, message = "Agent 描述不能超过 500 个字符") String description,
        @Size(max = 500, message = "头像 URL 不能超过 500 个字符") String avatarUrl) {
}
