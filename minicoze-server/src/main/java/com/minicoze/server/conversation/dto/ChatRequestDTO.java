package com.minicoze.server.conversation.dto;

import java.util.List;
import java.util.Map;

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
 * @param content        本轮用户输入，超长截断到 4000 字。
 * 可空：允许「只传图不打字」，由附件撑起本轮内容
 * @param variables      变量占位（如当前时间、用户昵称），可空
 * @param isPreview      预览态：临时试聊，会话不出现在列表里（但可按 id 访问）。
 *                       传 true 时用草稿版配置、跳过「未发布」校验。默认 false
 * @param attachmentIds  本轮附件 id（来自 /upload 的 fileId），最多 3 个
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

        /*
          content 不再是 @NotBlank。

          用户完全可以「只丢一张图过来、一个字都不打」，这时 content 为空
          但本轮仍是一条合法消息。若强制非空，前端就得给空字符串编造一句
          「看看这张图」——那是把业务规则硬塞给展示层，而且会污染历史记录
          （用户明明没说过这句话）。

          真正的非空校验放在业务层：content 与 attachmentIds 至少有一样，
          两样都空才拒绝。DTO 层的注解表达不了这种「或」关系。
        */
        @Size(max = 4000, message = "content 超长（上限 4000 字）")
        @Schema(description = "本轮用户输入的文本，上限 4000 字。"
                + "可空——允许只传附件不打字；但 content 与 attachmentIds 不能同时为空",
                example = "帮我总结一下这段代码的作用")
        String content,

        @Schema(description = "变量占位表，透传给模型（如当前时间、用户昵称），没有可不传")
        Map<String, Object> variables,

        @Schema(description = "预览态：用草稿配置试聊、跳过「未发布」校验，"
                + "会话不出现在列表里但可按 id 访问。默认 false", example = "false")
        Boolean isPreview,

        /*
          用 fileId 而不是 URL。

          URL 可以是任意字符串，若按 URL 去读对象，攻击者传一个内网地址
          就能让后端带着服务端凭据去访问 —— 典型的 SSRF。
          fileId 由 /upload 签发，后端反查 sys_file 拿到真实地址，
          调用方无法伪造指向。

          上限 3 个不是拍脑袋：视觉模型是串行调用的，单次约 3s，
          5 个就要 15s，用户会以为页面卡死。
        */
        @Size(max = 3, message = "单轮最多 3 个附件")
        @Schema(description = "本轮附件 id 列表（来自 /upload 的 fileId），最多 3 个。"
                + "与 content 至少传一样",
                example = "[\"2119411200187756546\"]")
        List<String> attachmentIds) {

    /** 预览态取值；null 按 false 处理 */
    // hidden=true：这是从 isPreview 派生的只读方法，不是一个独立的入参。
    // 不隐藏的话 springdoc 会把它当成第二个布尔字段 previewFlag 输出，调用方会以为能传。
    @Schema(hidden = true)
    public boolean isPreviewFlag() {
        return Boolean.TRUE.equals(isPreview);
    }

    /** 本轮是否带了附件 */
    @Schema(hidden = true)
    public boolean hasAttachments() {
        return attachmentIds != null && !attachmentIds.isEmpty();
    }
}
