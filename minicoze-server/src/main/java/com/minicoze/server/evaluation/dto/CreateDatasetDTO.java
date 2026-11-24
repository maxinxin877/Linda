package com.minicoze.server.evaluation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 创建评测集请求体。 */
public record CreateDatasetDTO(
        @NotBlank(message = "名称不能为空")
        @Size(max = 64, message = "名称最多 64 字符")
        String name,

        @Size(max = 500, message = "描述最多 500 字符")
        String description
) {
}
