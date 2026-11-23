package com.minicoze.server.evaluation.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 批量新增条目请求体。单次最多 50 条（超出由 service 抛 40000）。
 */
public record CreateItemsDTO(
        @NotEmpty(message = "items 不能为空")
        @Valid
        List<ItemDTO> items
) {
    public record ItemDTO(
            @NotBlank(message = "input 不能为空")
            @Size(max = 32000, message = "input 最多 32000 字符")
            String input,

            @Size(max = 32000, message = "expectedOutput 最多 32000 字符")
            String expectedOutput,

            @Size(max = 500, message = "备注最多 500 字符")
            String remark
    ) {
    }
}
