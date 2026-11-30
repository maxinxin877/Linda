package com.minicoze.server.knowledge.parser.pdf;

import java.util.List;

/**
 * 表格识别客户端（Phase 1）：Java → {@code minicoze-ai} 的 pdfplumber 子服务。
 *
 * <p>抽成接口是为了让 {@link StandardPdfStrategy} 可单测：测试用假客户端，
 * 不需要起 Python 服务。
 */
public interface PdfTableClient {

    /** 单页表格：行 × 列（单元格已 trim，空行已剔除） */
    record TablePage(int page, List<List<String>> rows) {
    }

    /** 一次调用的结果：表格 + 非致命提示 */
    record TableExtraction(List<TablePage> tables, List<String> warnings) {

        public TableExtraction {
            tables = tables == null ? List.of() : List.copyOf(tables);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }

    /** 当前环境是否可用（未启用/未配置地址时为 false，路由不会选它） */
    boolean available();

    /**
     * 识别指定页的表格。
     *
     * @throws RuntimeException 调用失败（超时/非 2xx/响应异常）时抛出，
     *                          由 {@link PdfParseService} 降级为 FAST 并记 warning
     */
    TableExtraction extract(byte[] pdfBytes, List<Integer> pages);
}