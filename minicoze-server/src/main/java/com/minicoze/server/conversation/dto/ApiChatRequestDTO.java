package com.minicoze.server.conversation.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

/**
 * 外部链路入参（核心 D 进程内自调用，真正商用在 SDK 侧）。
 *
 * <p>只收两个字段。刻意不收 {@code isPreview} / {@code stream}：两者都只有唯一合法值，
 * 是常量不是参数，收下等于给「传 true 怎么办」留一道必须写分支的口子。
 *
 * <p>删掉不影响 D：Spring Boot 默认关闭 {@code FAIL_ON_UNKNOWN_PROPERTIES}，D 继续传
 * 会被静默忽略。⚠️ 单向兼容——将来 E 加字段，D 侧必须能容忍。
 *
 * @param messages 完整消息列表，最后一条 user 视为本轮输入
 */
public record ApiChatRequestDTO(

        @NotNull(message = "agentId 不能为空")
        Long agentId,

        @NotEmpty(message = "messages 不能为空")
        @Valid
        List<ApiChatMessageDTO> messages) {
}