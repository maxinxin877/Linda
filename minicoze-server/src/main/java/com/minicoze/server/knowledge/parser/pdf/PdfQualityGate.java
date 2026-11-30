package com.minicoze.server.knowledge.parser.pdf;

import com.minicoze.server.knowledge.parser.DocBlock;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 质量门：判断「这份 PDF 用当前策略解析出来的结果值不值得索引」。
 *
 * <p>只产出 warnings，不抛异常。理由：低质量 ≠ 失败——文本层稀但仍有内容时，
 * 建索引总比整篇拒收好；把判断交给调用方（落库 + 前端提示 + 用户决定是否重解析）。
 * 真正的失败语义只有两种：解析异常（44017）与完全无文本层（44018）。
 *
 * <p>必须用「补扫合并后的块序列」求值：OCR/VLM 补上文本之后，再说「未抽取到文本层」
 * 就是自相矛盾。图片覆盖率是页面的物理事实，仍取探测值。
 */
@Component
public class PdfQualityGate {

    private final PdfParseProperties properties;

    public PdfQualityGate(PdfParseProperties properties) {
        this.properties = properties;
    }

    /** 兼容入口：直接对探测结果求值（未补扫时使用） */
    public List<String> evaluate(PdfProbe probe) {
        return evaluate(probe.blocks(), probe.pages(), probe.imageCoverage());
    }

    /**
     * 按最终块序列求值。
     *
     * @param blocks        补扫合并后的块（或未补扫时的探测块）
     * @param pages         总页数
     * @param imageCoverage 含图片页占比（物理事实，来自探测）
     */
    public List<String> evaluate(List<DocBlock> blocks, int pages, double imageCoverage) {
        List<String> warnings = new ArrayList<>();
        PdfParseProperties.Detect detect = properties.getDetect();

        long chars = 0L;
        long garbled = 0L;
        if (blocks != null) {
            for (DocBlock block : blocks) {
                String text = block.text() == null ? "" : block.text();
                chars += text.length();
                garbled += PdfTypeDetector.countGarbled(text);
            }
        }
        double charsPerPage = pages == 0 ? 0D : (double) chars / pages;
        double garbledRatio = chars == 0 ? 0D : (double) garbled / chars;

        if (chars == 0 && pages > 0) {
            warnings.add("未抽取到任何文本层（疑似扫描件）");
            return warnings;
        }
        if (pages > 0 && charsPerPage < detect.getScanCharsPerPage()) {
            warnings.add(String.format("每页文本仅 %.0f 字符（低于 %.0f），疑似图片/扫描件，检索效果可能很差",
                    charsPerPage, detect.getScanCharsPerPage()));
        } else if (charsPerPage < detect.getTextCharsPerPage()) {
            warnings.add(String.format("每页文本 %.0f 字符（低于 %.0f），可能是稀疏排版或部分页为图片",
                    charsPerPage, detect.getTextCharsPerPage()));
        }
        if (garbledRatio > detect.getGarbledRatioMax()) {
            warnings.add(String.format("疑似字体映射损坏（异常字符占比 %.2f%%），建议检查源文件",
                    garbledRatio * 100));
        }
        if (imageCoverage >= detect.getImageCoverageScan()) {
            warnings.add(String.format("含图片页占比 %.0f%%，可能是图片型文档",
                    imageCoverage * 100));
        }
        return warnings;
    }
}