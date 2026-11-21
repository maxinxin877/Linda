package com.minicoze.server.knowledge.parser.pdf;

/**
 * PDF 解析策略档位。
 *
 * <p>与「文件类型」是两层：{@code ParserRegistry} 先按 pdf 选中本包，
 * 再由 {@link PdfParseService} 在 PDF 内部按复杂度选一档。
 *
 * <p>本轮只实现 {@link #FAST}；{@link #STANDARD} 在 Phase 1 接 pdfplumber 表格识别，
 * {@link #OCR} / {@link #PRECISE} 只保留接口与开关（默认关闭）。
 */
public enum PdfStrategyKind {

    /** PDFBox 逐页文本抽取：有文本层的 PDF 的默认路径 */
    FAST,

    /** 版面/表格：Java 判候选页，表格结构交给 Python（pdfplumber） */
    STANDARD,

    /** 扫描件 OCR（Phase 2） */
    OCR,

    /** 视觉大模型 + 阅读顺序重排（Phase 3） */
    PRECISE
}