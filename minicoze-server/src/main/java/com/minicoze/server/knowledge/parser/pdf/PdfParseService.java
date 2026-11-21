package com.minicoze.server.knowledge.parser.pdf;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.parser.DocBlock;
import com.minicoze.server.knowledge.parser.ParsedDocument;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * PDF 解析编排：探测 → 路由 → 执行 → 质量门 → 降级。
 *
 * <p>只做 PDF 内部的事，对外仍返回 {@link ParsedDocument}（块序列），
 * 因此 {@code ParserRegistry}、切片器、切分预览都不需要知道这里的存在。
 *
 * <p>失败语义保持与改造前一致：
 * 加载/解析异常 → 44017；有页但完全没有文本层 → 44018（消息里点明「疑似扫描件，OCR 未启用」）。
 * 新增的只有 warnings（不阻断）与 strategy / parseMs（可观测字段）。
 */
@Service
public class PdfParseService {

    private static final Logger log = LoggerFactory.getLogger(PdfParseService.class);

    private final PdfTypeDetector detector;
    private final PdfQualityGate qualityGate;
    private final PdfParseProperties properties;
    private final Map<PdfStrategyKind, PdfParserStrategy> strategies;

    public PdfParseService(PdfTypeDetector detector,
                           PdfQualityGate qualityGate,
                           PdfParseProperties properties,
                           List<PdfParserStrategy> strategyList) {
        this.detector = detector;
        this.qualityGate = qualityGate;
        this.properties = properties;
        Map<PdfStrategyKind, PdfParserStrategy> map = new EnumMap<>(PdfStrategyKind.class);
        for (PdfParserStrategy strategy : strategyList) {
            map.put(strategy.kind(), strategy);
        }
        this.strategies = map;
    }

    public ParsedDocument parse(byte[] bytes) {
        long startedAt = System.currentTimeMillis();
        PdfProbe probe = detector.probe(bytes);

        if (probe.pages() > properties.getMaxPages()) {
            // 页数炸弹：直接失败，别把索引线程拖到补偿任务兜底
            throw new BusinessException(ErrorCode.DOCUMENT_PARSE_FAILED,
                    "PDF 页数超过上限（" + probe.pages() + " > " + properties.getMaxPages() + "）");
        }

        List<String> warnings = new ArrayList<>(qualityGate.evaluate(probe));
        PdfStrategyKind chosen = route(probe);
        PdfStrategyResult result = run(chosen, probe, warnings);

        if (result.blocks().isEmpty() && probe.pages() > 0) {
            throw new BusinessException(ErrorCode.DOCUMENT_NO_TEXT_LAYER,
                    "PDF 无可提取文本（疑似扫描件，OCR 未启用；开启后可重新解析）");
        }

        int parseMs = (int) (System.currentTimeMillis() - startedAt);
        log.info("[knowledge] PDF 解析完成 strategy={} pages={} charsPerPage={} parseMs={} warnings={}",
                result.kind(), probe.pages(), Math.round(probe.charsPerPage()), parseMs, warnings.size());
        return new ParsedDocument("pdf", probe.pages(), result.blocks(),
                result.kind().name(), parseMs, warnings);
    }

    /**
     * 选策略：按 enabled-strategies 的顺序尝试，第一个「已启用且 supports」的胜出；
     * 全都不可用时回落 FAST（FAST 永远可用，是兜底）。
     */
    private PdfStrategyKind route(PdfProbe probe) {
        for (PdfStrategyKind kind : List.of(PdfStrategyKind.STANDARD, PdfStrategyKind.OCR, PdfStrategyKind.PRECISE)) {
            if (!enabled(kind)) {
                continue;
            }
            PdfParserStrategy strategy = strategies.get(kind);
            if (strategy != null && strategy.supports(probe)) {
                return kind;
            }
        }
        return PdfStrategyKind.FAST;
    }

    private boolean enabled(PdfStrategyKind kind) {
        List<String> enabled = properties.getEnabledStrategies();
        if (enabled == null) {
            return false;
        }
        for (String value : enabled) {
            if (value != null && value.equalsIgnoreCase(kind.name())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 执行策略；非 FAST 策略失败时降级回 FAST 并记 warning。
     * <p>FAST 自身失败不降级（它就是兜底），直接抛出。
     */
    private PdfStrategyResult run(PdfStrategyKind chosen, PdfProbe probe, List<String> warnings) {
        PdfParserStrategy strategy = strategies.get(chosen);
        if (strategy == null) {
            if (chosen != PdfStrategyKind.FAST && strategies.containsKey(PdfStrategyKind.FAST)) {
                warnings.add(chosen + " 策略未装配，已降级为 FAST");
                return strategies.get(PdfStrategyKind.FAST).parse(probe);
            }
            throw new BusinessException(ErrorCode.DOCUMENT_PARSE_FAILED, "PDF 解析策略未装配：" + chosen);
        }
        try {
            return strategy.parse(probe);
        } catch (RuntimeException e) {
            if (chosen == PdfStrategyKind.FAST) {
                throw e;
            }
            // 降级不是失败：Python 服务挂了不应该让整篇文档入不了库
            log.warn("[knowledge] PDF 策略 {} 失败，降级 FAST：{}", chosen, e.getMessage());
            warnings.add(chosen + " 策略失败，已降级为 FAST：" + e.getMessage());
            return strategies.get(PdfStrategyKind.FAST).parse(probe);
        }
    }
}