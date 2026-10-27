package com.minicoze.server.modelmanagement.vo;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/** 服务商列表（本接口数据量小，不分页） */
public record ModelProviderListVO(

        @Schema(description = "总数", example = "4")
        int total,

        @Schema(description = "服务商列表")
        List<ModelProviderVO> list) {
}
