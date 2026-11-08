package com.minicoze.server.conversation.vo;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 回收站分页出参。
 *
 * 与 {@link ConversationListVO} 结构一致（list/total/page/size 平铺），
 * 只是元素换成带剩余天数的 {@link RecycleBinItemVO}。
 */
@Schema(description = "回收站列表与分页信息")
public record RecycleBinPageVO(

        @Schema(description = "当前页条目，按删除时间倒序。无数据时为空数组 [] 而不是 null")
        List<RecycleBinItemVO> list,

        @Schema(description = "回收站总条数（不受分页影响）", example = "3")
        long total,

        @Schema(description = "当前页码，从 1 开始", example = "1")
        int page,

        @Schema(description = "每页条数", example = "20")
        int size,

        @Schema(description = "保留期天数，前端用于文案「删除后 N 天内可恢复」", example = "30")
        int retentionDays) {
}
