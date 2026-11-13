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
        Integer nextCursor,

        /**
         * 上下文被压缩到哪个 seq（含）。
         *
         * 前端据此在消息列表中间渲染一条「之前 N 轮已压缩」的分隔标记。
         * 为 null 表示该会话从未压缩过。
         *
         * 标记**刻意不落库成一条 message**：那会占用 seq、干扰轮数计算
         * （nextSeqs 按消息条数推），也会污染 historyOf 的历史过滤。
         * 只用一个边界值，前端按它决定在哪插入即可。
         */
        @Schema(description = "上下文已压缩到的 seq（含）；null 表示从未压缩。"
                + "前端在 seq 等于该值的消息之后渲染压缩标记", example = "20")
        Integer summaryUntilSeq,

        /**
         * 压缩生成的摘要正文。
         *
         * 给前端展开查看用。用户早期交代的约束（行业、格式要求）只在摘要里，
         * 不展示的话，模型后续违反约束时用户无法判断是摘要丢了还是模型没遵守。
         *
         * 只在未压缩时为 null，与 summaryUntilSeq 一起返回，避免前端多一次请求。
         */
        @Schema(description = "压缩摘要正文；未压缩时 null")
        String summaryContent) {
}