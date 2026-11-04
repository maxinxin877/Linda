package com.minicoze.server.agent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "Agent 列表查询条件")
public record AgentQueryDTO(
        @Schema(description = "页码，从 1 开始", example = "1")
        @Min(value = 1, message = "page 必须大于等于 1")
        Integer page,

        @Schema(description = "每页条数，最大 100", example = "20")
        @Min(value = 1, message = "pageSize 必须大于等于 1")
        @Max(value = 100, message = "pageSize 不能超过 100")
        Integer pageSize,

        @Schema(description = "按状态筛选", example = "PUBLISHED")
        @Pattern(regexp = "^(DRAFT|PUBLISHED|ARCHIVED)$", message = "status 不合法")
        String status,

        @Schema(description = "按名称模糊搜索")
        @Size(max = 100, message = "name 不能超过 100 个字符")
        String name) {

    public AgentQueryDTO {
        if (page == null) {
            page = 1;
        }
        if (pageSize == null) {
            pageSize = 20;
        }
    }
}
