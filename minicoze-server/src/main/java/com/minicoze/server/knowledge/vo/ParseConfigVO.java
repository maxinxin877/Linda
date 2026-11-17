package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 解析配置视图。 */
@Schema(description = "解析配置")
public record ParseConfigVO(
        @Schema(description = "去页眉页脚（仅 PDF 有效）") Boolean removeHeaderFooter,
        @Schema(description = "去页码行") Boolean removePageNumbers,
        @Schema(description = "去重复块") Boolean removeDuplicateBlocks,
        @Schema(description = "表格双版本") Boolean tableDualVersion,
        @Schema(description = "上下文增强") Boolean contextEnhancement) {
}
