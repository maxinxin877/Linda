package com.minicoze.server.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 解析配置入参（独立端点，避免和「字段缺省 = 不改」的更新语义混淆）。
 *
 * 五个字段都可空：null = 该项关闭。整体为空 = 清空库级值，
 * 新登记文档回到「全关」（与上线前一致）。
 */
@Schema(description = "解析配置入参（null = 关闭该项）")
public record ParseConfigDTO(
        @Schema(description = "去页眉页脚（仅 PDF 有效：只有 PDF 有页边界才判得出跨页重复）")
        Boolean removeHeaderFooter,
        @Schema(description = "去页码行（纯数字 / 第N页 / Page N / - N -）")
        Boolean removePageNumbers,
        @Schema(description = "去重复块（归一化后出现 ≥3 次只留首次）")
        Boolean removeDuplicateBlocks,
        @Schema(description = "表格双版本：向量用自然语言行描述，人读的那份仍是表格")
        Boolean tableDualVersion,
        @Schema(description = "上下文增强：向量前置文档名（default 档忽略）")
        Boolean contextEnhancement) {
}
