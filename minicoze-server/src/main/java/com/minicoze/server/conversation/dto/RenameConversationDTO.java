package com.minicoze.server.conversation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

 /**
 * PATCH /conversations/{id} 入参（重命名）。
 *
 * @param title 新标题，必填。1~255 字，超长截断到 255（与 conversation.title 列宽一致）
 */
public record RenameConversationDTO(

        @NotBlank(message = "title 不能为空")
        @Size(max = 255, message = "title 超长（上限 255）")
        String title) {
}
