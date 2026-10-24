package com.minicoze.server.conversation.dto;

import java.util.Map;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * POST /conversations/chat 入参（流式对话，唯一入口）。
 *
 * 🔴 conversationId 可空 = 会话延迟创建：
 * 本项目没有「创建会话」接口。首轮对话不传 conversationId，服务端新建会话并在
 * start 帧里下发 id；后续对话必须带上。
 *
 * 🔴 ID 用 Long：DB 层是 BIGINT（团队已对齐口径）。
 * 浏览器传来的可能是字符串（出参序列化成字符串防 JS 精度丢失），
 * Jackson 能把 "1857394857386752000" 自动转成 Long；反过来 Long 序列化出去
 * 又会被 JacksonConfig 转回字符串——**对前端完全无感**。
 *
 * @param conversationId 会话 id。可空——为空则新建会话（延迟创建）
 * @param agentId        Agent id，必填
 * @param content        用户输入本轮内容，必填，超长截断到 4000 字
 * @param variables      变量占位（如当前时间、用户昵称），可空
 * @param isPreview      预览态：临时试聊，会话不出现在列表里（但可按 id 访问）。
 *                      传 true 时用草稿版 Agent 配置、跳过「未发布」校验。默认 false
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
