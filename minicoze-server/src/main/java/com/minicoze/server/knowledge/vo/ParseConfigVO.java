package com.minicoze.server.knowledge.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 解析配置视图。 */
@Schema(description = "解析配置")
public record ParseConfigVO(
        @Schema(description = "去页眉页脚（仅 PDF 有效）") Boolean removeHeaderFooter,
        @Schema(description = "去页码行") Boolean removePageNumbers,
        @Schema(description = "去重复块") Boolean removeDuplicateBlocks,
        @Schema(description = "表格双版本") Boolean tableDualVersion,
        @Schema(description = "上下文增强") Boolean contextEnhancement,
        @Schema(description = "云端识别：无文本层/文本过稀的页发云 OCR（按页计费）") Boolean cloudOcr,
        @Schema(description = "视觉模型兜底：OCR 后仍低质量的页交 VLM（按量计费，依赖云端识别）") Boolean cloudVlm,
        @Schema(description = "视觉模型配置 id（库级选择；空 = 未选择，不会调用 VLM）") Long vlmModelConfigId) {
}
