package com.minicoze.server.knowledge.parser.pdf;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 质量门：判断「这份 PDF 用当前策略解析出来的结果值不值得索引」。
 *
 * <p>只产出 warnings，不抛异常。理由：低质量 ≠ 失败——文本层稀但仍有内容时，
 * 建索引总比整篇拒收好；把判断交给调用方（落库 + 前端提示 + 用户决定是否重解析）。
 * 真正的失败语义只有两种：解析异常（44017）与完全无文本层（44018）。
 */
@Component
public class PdfQualityGate {

    private final PdfParseProperties properties;

    public PdfQualityGate(PdfParseProperties properties) {
        this.properties = properties;
    }

    public List<String> evaluate(PdfProbe probe) {
        List<String> warnings = new ArrayList<>();
        PdfParseProperties.Detect detect = properties.getDetect();

        if (probe.textless()) {
            warnings.add("未抽取到任何文本层（疑似扫描件）");
            return warnings;
        }
        if (probe.pages() > 0 && probe.charsPerPage() < detect.getScanCharsPerPage()) {
            warnings.add(String.format("每页文本仅 %.0f 字符（低于 %.0f），疑似图片/扫描件，检索效果可能很差",
                    probe.charsPerPage(), detect.getScanCharsPerPage()));
        } else if (probe.charsPerPage() < detect.getTextCharsPerPage()) {
            warnings.add(String.format("每页文本 %.0f 字符（低于 %.0f），可能是稀疏排版或部分页为图片",
                    probe.charsPerPage(), detect.getTextCharsPerPage()));
        }
        if (probe.garbledRatio() > detect.getGarbledRatioMax()) {
            warnings.add(String.format("疑似字体映射损坏（异常字符占比 %.2f%%），建议检查源文件",
                    probe.garbledRatio() * 100));
        }
        if (probe.imageCoverage() >= detect.getImageCoverageScan()) {
            warnings.add(String.format("含图片页占比 %.0f%%，可能是图片型文档",
                    probe.imageCoverage() * 100));
        }
        return warnings;
    }
}