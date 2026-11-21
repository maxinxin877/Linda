package com.minicoze.server.knowledge.parser.pdf;

/**
 * PDF 解析策略。
 *
 * <p>策略之间共享 {@link PdfProbe}：探测已经抽出了块，所以 Fast 策略几乎零成本，
 * 其它策略只在需要时对探测结果做「增强/替换」。
 *
 * <p>{@link #supports(PdfProbe)} 必须诚实地反映「当前环境能不能跑」：
 * 例如 STANDARD 在 Python 子服务未配置/不可用时返回 false，
 * 而不是先路由过去再失败——后者会把一次简单的入库拖成超时 + 降级。
 */
public interface PdfParserStrategy {

    PdfStrategyKind kind();

    /** 该策略是否适用于这份 PDF（也是「能力是否可用」的判断点） */
    boolean supports(PdfProbe probe);

    /**
     * 执行解析。
     *
     * @param probe    探测结果（已含逐页块，Fast 可直接复用）
     * @param pdfBytes 原始字节（表格识别等需要重新读页面的策略使用）
     */
    PdfStrategyResult parse(PdfProbe probe, byte[] pdfBytes);
}