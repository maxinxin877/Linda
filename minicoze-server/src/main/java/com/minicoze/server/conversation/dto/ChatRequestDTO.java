package com.minicoze.server.conversation.dto;

import java.util.Map;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * POST /conversations/chat 入参（流式对话唯一入口）。
 *
 * 🔴 conversationId 可空 = 会话延迟创建：本项目没有「创建会话」接口。首轮不传，
 * 服务端新建会话并在 start 帧下发 id；后续必须带上。
 *
 * 🔴 ID 用 Long：DB 层是 BIGINT。浏览器出参是字符串（JacksonConfig 防 JS 精度丢失），
 * 入参字符串也能被 Jackson 自动转 Long——对前端完全无感。
 *
 * @param conversationId 会话 id。可空——为空则新建会话（延迟创建）
 * @param agentId        Agent id，必填
 * @param content        本轮用户输入，必填，超长截断到 4000 字
 * @param variables      变量占位（如当前时间、用户昵称），可空
 * @param isPreview      预览态：临时试聊，会话不出现在列表里（但可按 id 访问）。
 *                       传 true 时用草稿版配置、跳过「未发布」校验。默认 false
 */
public record ChatRequestDTO(

        Long conversationId,

        @NotNull(message = "agentId 不能为空")
        Long agentId,

        @NotBlank(message = "content 不能为空")
        @Size(max = 4000, message = "content 超长（上限 4000 字）")
        String content,

        Map<String, Object> variables,

        Boolean isPreview) {

    /** 预览态取值；null 按 false 处理 */
    public boolean isPreviewFlag() {
        return Boolean.TRUE.equals(isPreview);
    }
}