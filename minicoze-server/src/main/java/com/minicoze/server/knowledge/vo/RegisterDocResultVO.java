package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 登记结果：duplicated=true 时 HTTP 200 + code=44005，doc 为原文档（携带原 docId）；
 * 否则 code=0，doc 为新登记文档。
 */
@Schema(description = "文档登记结果")
public record RegisterDocResultVO(
        @Schema(description = "文档视图") DocVO doc,
        @Schema(description = "是否命中同库同 file_hash 去重") boolean duplicated) {
}