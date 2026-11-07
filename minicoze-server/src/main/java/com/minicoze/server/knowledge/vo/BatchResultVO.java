package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * 2.11 批量操作结果。
 *
 * <p>逐项返回成功/失败，不因单条失败而整体回滚 —— 批量删除/重解析的目的是
 * 「一次处理掉一批」，让用户看到哪几条成功、哪几条失败并能针对性重试。
 */
@Schema(description = "批量操作结果")
public record BatchResultVO(
        @Schema(description = "请求条数") Integer total,
        @Schema(description = "成功条数") Integer succeeded,
        @Schema(description = "失败条数") Integer failed,
        @Schema(description = "逐项结果") List<BatchItemVO> items) {

    /** 单条结果。 */
    @Schema(description = "批量操作单项结果")
    public record BatchItemVO(
            @Schema(description = "文档 ID（字符串雪花）") String documentId,
            @Schema(description = "是否成功") Boolean success,
            @Schema(description = "失败时的业务错误码；成功为 null") Integer code,
            @Schema(description = "失败时的原因说明；成功为简要描述") String message) {
    }
}
