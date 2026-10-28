package com.minicoze.server.conversation.dto;

import java.util.Map;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * POST /conversations/chat 入参（流式对话唯一入口）。
 *
 * conversationId 可空 = 会话延迟创建：本项目没有「创建会话」接口。首轮不传，
 * 服务端新建会话并在 start 帧下发 id；后续必须带上。
 *
 * ID 用 Long：DB 层是 BIGINT。浏览器出参是字符串（JacksonConfig 防 JS 精度丢失），
 * 入参字符串也能被 Jackson 自动转 Long——对前端完全无感。
 *
 * @param conversationId 会话 id。可空——为空则新建会话（延迟创建）
 * @param agentId        Agent id，必填
 * @param content        本轮用户输入，必填，超长截断到 4000 字
 * @param variables      变量占位（如当前时间、用户昵称），可空
 * @param isPreview      预览态：临时试聊，会话不出现在列表里（但可按 id 访问）。
 *                       传 true 时用草稿版配置、跳过「未发布」校验。默认 false
 */
@Schema(description = "流式对话请求体")
public record ChatRequestDTO(

        @Schema(description = "会话 id。首轮不传（服务端新建并在 start 帧下发），后续必须带上",
                example = "1900000000000001001")
        Long conversationId,

        @NotNull(message = "agentId 不能为空")
        @Schema(description = "Agent id", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "1900000000000002001")
        Long agentId,

        @NotBlank(message = "content 不能为空")
        @Size(max = 4000, message = "content 超长（上限 4000 字）")
        @Schema(description = "本轮用户输入的完整文本，上限 4000 字",
                requiredMode = Schema.RequiredMode.REQUIRED,
                example = "帮我总结一下这段代码的作用")
        String content,

        @Schema(description = "变量占位表，透传给模型（如当前时间、用户昵称），没有可不传")
        Map<String, Object> variables,

        @Schema(description = "预览态：用草稿配置试聊、跳过「未发布」校验，"
                + "会话不出现在列表里但可按 id 访问。默认 false", example = "false")
        Boolean isPreview) {

    /** 预览态取值；null 按 false 处理 */
    // hidden=true：这是从 isPreview 派生的只读方法，不是一个独立的入参。
    // 不隐藏的话 springdoc 会把它当成第二个布尔字段 previewFlag 输出，调用方会以为能传。
    @Schema(hidden = true)
    public boolean isPreviewFlag() {
        return Boolean.TRUE.equals(isPreview);
    }
}