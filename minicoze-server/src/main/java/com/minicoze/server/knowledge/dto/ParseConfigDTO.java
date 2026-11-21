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
        Boolean contextEnhancement,
        @Schema(description = "云端识别：无文本层/文本过稀的页面发送到云 OCR（按页计费，内容出网）")
        Boolean cloudOcr,
        @Schema(description = "视觉模型兜底：OCR 后仍低质量的页面交给 VLM（按量计费）；依赖云端识别")
        Boolean cloudVlm,
        @Schema(description = "视觉模型配置 id（知识库级选择；未选则即使开启兜底也不会调用 VLM）")
        Long vlmModelConfigId) {

    /**
     * 兼容构造：老调用方（历史测试/内部构造）只给前五项时，云端开关视为未设置。
     */
    public ParseConfigDTO(Boolean removeHeaderFooter,
                          Boolean removePageNumbers,
                          Boolean removeDuplicateBlocks,
                          Boolean tableDualVersion,
                          Boolean contextEnhancement) {
        this(removeHeaderFooter, removePageNumbers, removeDuplicateBlocks,
                tableDualVersion, contextEnhancement, null, null, null);
    }

    /** 兼容构造：给了云端开关但没给视觉模型 id（VLM 视为未选择） */
    public ParseConfigDTO(Boolean removeHeaderFooter,
                          Boolean removePageNumbers,
                          Boolean removeDuplicateBlocks,
                          Boolean tableDualVersion,
                          Boolean contextEnhancement,
                          Boolean cloudOcr,
                          Boolean cloudVlm) {
        this(removeHeaderFooter, removePageNumbers, removeDuplicateBlocks,
                tableDualVersion, contextEnhancement, cloudOcr, cloudVlm, null);
    }
}
