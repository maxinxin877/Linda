package com.minicoze.server.knowledge.parser.pdf;

import java.util.List;

/**
 * 云端 OCR 客户端（Phase 3B：阿里云通用文字识别）。
 *
 * <p>只在「该知识库允许云端识别」且页面没有文本层/文本过稀时调用，
 * 由 {@link PdfParseService} 做页级补扫；失败必须抛异常，让编排层降级而不是整篇失败。
 */
public interface CloudOcrClient {

    /** 单页识别结果：文本 + 平均置信度（0..1；厂商不给时用 0 表示未知） */
    record OcrPage(int page, String text, double confidence) {
    }

    /** 是否可用（凭据/开关/依赖齐备） */
    boolean available();

    /**
     * 识别指定页。
     *
     * @param pdfBytes PDF 字节（本类自己渲染页面）
     * @param pages    需要识别的页号（1-based），调用方已按上限裁剪
     */
    List<OcrPage> recognize(byte[] pdfBytes, List<Integer> pages);
}