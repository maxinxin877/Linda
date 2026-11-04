package com.minicoze.server.modelmanagement.vo;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/** 模型配置分页出参（结构对齐接口文档 1.3） */
public record ModelConfigPageVO(

        @Schema(description = "总条数", example = "12")
        long total,

        @Schema(description = "当前页", example = "1")
        int page,

        @Schema(description = "每页条数", example = "20")
        int pageSize,

        @Schema(description = "当页数据")
        List<ModelConfigVO> list) {
}
