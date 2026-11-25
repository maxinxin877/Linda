package com.minicoze.server.evaluation.vo;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 评测集详情：头部信息 + 当前页条目。
 *
 * <p>{@code itemTotal} 是条目总数，{@code items} 只是当前页；
 * 条目超过一页时前端要靠它显示「共 N 条」并翻页（接口文档 §八 ①）。
 */
public record DatasetDetailVO(
        String id,
        String name,
        String description,
        int itemTotal,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "Asia/Shanghai")
        LocalDateTime createdAt,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "Asia/Shanghai")
        LocalDateTime updatedAt,
        List<ItemVO> items
) {
    public record ItemVO(
            String id,
            String input,
            String expectedOutput,
            String remark,
            @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "Asia/Shanghai")
            LocalDateTime createdAt
    ) {
    }
}
