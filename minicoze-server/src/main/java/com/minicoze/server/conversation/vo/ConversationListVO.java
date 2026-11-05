package com.minicoze.server.conversation.vo;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 会话列表出参（含分页信息）。
 *
 * 分页信息与 list 平铺而非嵌套 pagination 对象：列表为空时 total 仍有意义
 * （前端据此区分「没有数据」与「翻过头了」）。
 */
@Schema(description = "会话列表与分页信息")
public record ConversationListVO(

        @Schema(description = "当前页会话，按 updatedAt 倒序。无数据时为空数组 [] 而不是 null")
        List<ConversationVO> list,

        @Schema(description = "该筛选条件下的总条数（不受分页影响），前端据此算总页数", example = "37")
        long total,

        @Schema(description = "当前页码，从 1 开始", example = "1")
        int page,

        @Schema(description = "每页条数", example = "20")
        int size) {
}