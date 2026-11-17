package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 2.16 重新解析的请求体。
 *
 * 为什么要有这个字段：READY 文档的切片可能被人手工编辑过（内容、启用状态）。
 * 重新解析 = 物理删掉全部切片再重建，手工编辑会无声消失。
 * 这属于「覆盖用户已编辑内容」，必须由调用方显式确认，后端不替用户决定。
 *
 * FAILED 文档不需要确认：它本来就没有可用切片，重建不丢任何东西。
 *
 * @param confirmOverwrite 是否确认覆盖手工编辑过的切片。READY 文档必传 true，否则返回 44002。
 * @param chunkConfig      本次重解析使用的切片配置；不传 = 沿用该文档原来的配置快照。
 *                         显式传了才会覆盖快照 —— 存量文档不会被库级默认的改动静默换掉切法。
 */
@Schema(description = "2.16 重新解析请求体")
public record ReparseDocDTO(
        @Schema(description = "是否确认覆盖手工编辑过的切片；READY 文档必传 true")
        Boolean confirmOverwrite,

        @Schema(description = "本次重解析使用的切片配置；不传 = 沿用原快照")
        ChunkConfigDTO chunkConfig,

        @Schema(description = "本次重解析使用的解析配置；不传 = 沿用原快照")
        ParseConfigDTO parseConfig) {
}
