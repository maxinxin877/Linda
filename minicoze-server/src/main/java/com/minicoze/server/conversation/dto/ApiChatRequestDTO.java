package com.minicoze.server.conversation.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 外部链路入参（核心 D 进程内自调用，真正商用在 SDK 侧）。
 *
 * 只收两个字段。刻意不收 {@code isPreview} / {@code stream}：两者都只有唯一合法值，
 * 是常量不是参数，收下等于给「传 true 怎么办」留一道必须写分支的口子。
 *
 * 删掉不影响 D：Spring Boot 默认关闭 {@code FAIL_ON_UNKNOWN_PROPERTIES}，D 继续传
 * 会被静默忽略。单向兼容——将来 E 加字段，D 侧必须能容忍。
 *
 * @param messages 完整消息列表，最后一条 user 视为本轮输入
 */
@Schema(description = "外部 SDK 对话请求体")
public record ApiChatRequestDTO(

        @NotNull(message = "agentId 不能为空")
        @Schema(description = "Agent id。只跑正式发布版配置，草稿态不可用",
                requiredMode = Schema.RequiredMode.REQUIRED,
                example = "1900000000000002001")
        Long agentId,

        @Schema(description = "评测内部使用的固定已发布版本；普通 SDK 调用不传")
        Long publishedVersionId,

        @NotEmpty(message = "messages 不能为空")
        @Valid
        @Schema(description = "完整消息列表，最后一条 user 视为本轮输入；"
                + "其中的 system 会被抽出合并进 systemPrompt，不会原样透传",
                requiredMode = Schema.RequiredMode.REQUIRED)
        List<ApiChatMessageDTO> messages) {

    /** 兼容普通对话旧调用点；固定版本只由评测内部链路显式传入。 */
    public ApiChatRequestDTO(Long agentId, List<ApiChatMessageDTO> messages) {
        this(agentId, null, messages);
    }
}
