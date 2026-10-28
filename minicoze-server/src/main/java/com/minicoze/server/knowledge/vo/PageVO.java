package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 统一分页信封 data：{total, page, pageSize, list}。 */
@Schema(description = "分页结果")
public record PageVO<T>(
        @Schema(description = "总行数") long total,
        @Schema(description = "当前页（从 1 开始）") long page,
        @Schema(description = "每页条数") long pageSize,
        @Schema(description = "当前页数据") List<T> list) {
}