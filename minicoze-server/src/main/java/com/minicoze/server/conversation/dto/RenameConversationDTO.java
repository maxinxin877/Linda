package com.minicoze.server.conversation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * PATCH /conversations/{id} 入参（重命名）。
 *
 * @param title 新标题，必填。1~255 字（与 conversation.title 列宽一致）
 */
@Schema(description = "重命名会话请求体")
public record RenameConversationDTO(

        @NotBlank(message = "title 不能为空")
        @Size(max = 255, message = "title 超长（上限 255）")
        @Schema(description = "新标题，1~255 字", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "向量数据库入门讨论")
        String title) {
}
