package com.minicoze.server.conversation.vo;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 消息分页出参（游标分页，非 offset 分页）。
 *
 * 为什么用游标：offset 分页在「继续对话」场景会错乱——用户翻页过程中又发了新消息，
 * 页码整体后移，已看过的消息会重复出现。游标基于 seq（单调递增且不变）结果稳定。
 */
@Schema(description = "历史消息分页（游标分页）")
public record MessagePageVO(

        @Schema(description = "当前页消息，按 seq 倒序（最新的在前）。无数据时为空数组 [] 而不是 null")
        List<MessageVO> list,

        @Schema(description = "该会话的消息总数（不受分页影响）", example = "42")
        long total,

        @Schema(description = "下一页游标，原样传给下次请求的 cursor。为 null 表示已经到底，不用再翻",
                example = "38")
        Integer nextCursor) {
}