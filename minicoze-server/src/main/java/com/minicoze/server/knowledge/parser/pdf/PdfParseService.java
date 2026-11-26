package com.minicoze.server.knowledge.parser.pdf;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.parser.BlockType;
import com.minicoze.server.knowledge.parser.DocBlock;
import com.minicoze.server.knowledge.parser.ParseConfig;
import com.minicoze.server.knowledge.parser.ParsedDocument;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * PDF 解析编排：探测 → 路由 → 执行 → 质量门 → 页级云端补扫 → 降级。
 *
 * <p>对外仍返回 {@link ParsedDocument}（块序列），因此 {@code ParserRegistry}、切片器、
 * 切分预览都不需要知道这里的存在。
 *
 * <p>页级补扫（Phase 3）：只有**该知识库允许云端识别**（{@link ParseConfig#cloudOcr()}）时，
 * 才把「没有文本层 / 文本过稀」的页面交给云端 OCR；OCR 后仍低质量的页再交给视觉模型兜底
 * （{@link ParseConfig#cloudVlm()}）。两者都是可选 Bean：没有实现时静默跳过。
 *
 * <p>失败语义保持与改造前一致：加载/解析异常 → 44017；有页但完全没有文本层 → 44018。
 * 云端补扫失败只记 warning，不改变整篇结果。
 */
@Service
public class PdfParseService {

    private static final Logger log = LoggerFactory.getLogger(PdfParseService.class);

    private final PdfTypeDetector detector;
    private final PdfQualityGate qualityGate;
    private final PdfParseProperties properties;
    private final Map<PdfStrategyKind, PdfParserStrategy> strategies;
    private final Optional<CloudOcrClient> ocrClient;
    private final Optional<CloudVlmClient> vlmClient;
    private final Optional<MineruClient> mineruClient;

    public PdfParseService(PdfTypeDetector detector,
                           PdfQualityGate qualityGate,
                           PdfParseProperties properties,
                           List<PdfParserStrategy> strategyList,
                           Optional<CloudOcrClient> ocrClient,
                           Optional<CloudVlmClient> vlmClient,
                           Optional<MineruClient> mineruClient) {
        this.detector = detector;
        this.qualityGate = qualityGate;
        this.properties = properties;
        this.ocrClient = ocrClient == null ? Optional.empty() : ocrClient;
        this.vlmClient = vlmClient == null ? Optional.empty() : vlmClient;
        this.mineruClient = mineruClient == null ? Optional.empty() : mineruClient;
        Map<PdfStrategyKind, PdfParserStrategy> map = new EnumMap<>(PdfStrategyKind.class);
        for (PdfParserStrategy strategy : strategyList) {
            map.put(strategy.kind(), strategy);
        }
        this.strategies = map;
    }

    /** 兼容入口：没有库级配置时按「全关」处理（行为与改造前一致） */
    public ParsedDocument parse(byte[] bytes) {
        return parse(bytes, ParseConfig.defaults());
    }

    public ParsedDocument parse(byte[] bytes, ParseConfig config) {
        return parse(bytes, config, true);
    }

    /**
     * @param allowMineru 是否允许整篇 MinerU：索引/重建传 true；切分预览传 false（预览要秒回，不能等整篇模型）
     */
    public ParsedDocument parse(byte[] bytes, ParseConfig config, boolean allowMineru) {
        long startedAt = System.currentTimeMillis();
        // 增强总预算：MinerU 与 OCR/VLM 共享，避免两段各自超时叠加撞索引兜底
        long deadline = startedAt + Math.max(0L, properties.getSupplementBudgetMs());
        PdfProbe probe = detector.probe(bytes);

        if (probe.pages() > properties.getMaxPages()) {
            // 页数炸弹：直接失败，别把索引线程拖到补偿任务兜底
            throw new BusinessException(ErrorCode.DOCUMENT_PARSE_FAILED,
                    "PDF 页数超过上限（" + probe.pages() + " > " + properties.getMaxPages() + "）");
        }

        List<String> warnings = new ArrayList<>();
        PdfStrategyKind chosen = route(probe);
        PdfStrategyResult base = run(chosen, probe, bytes, warnings);

        // 文档级兜底：Fast/Standard 之后，低质量页占比过高或完全没有文本层 → 整篇交给 MinerU。
        // MinerU 是「替换」语义（它输出整篇结构化块），不能与常规补扫叠加，否则同页内容重复。
        List<DocBlock> merged = base.blocks();
        boolean usedMineru = false;
        if (allowMineru && shouldUseMineru(merged, probe)) {
            if (System.currentTimeMillis() >= deadline) {
                warnings.add("解析增强总预算已用尽（" + properties.getSupplementBudgetMs()
                        + "ms），跳过 MinerU");
            } else {
                try {
                    MineruClient.MineruResult result = mineruClient.get().parse(bytes);
                    if (!result.isEmpty()) {
                        merged = result.blocks();
                        usedMineru = true;
                        warnings.add("MinerU 整篇兜底：解析 " + result.pages() + " 页，"
                                + result.blocks().size() + " 块");
                        warnings.addAll(result.warnings());
                    } else {
                        warnings.add("MinerU 未解析出内容，回退常规补扫");
                    }
                } catch (RuntimeException e) {
                    log.warn("[knowledge] MinerU 兜底失败：{}", e.getMessage());
                    warnings.add("MinerU 失败，回退常规补扫：" + e.getMessage());
                }
            }
        }

        Supplement supplement = usedMineru
                ? new Supplement(merged, false, false)
                : supplement(merged, probe, config, bytes, warnings, deadline);
        List<DocBlock> blocks = supplement.blocks();

        if (blocks.isEmpty() && probe.pages() > 0) {
            throw new BusinessException(ErrorCode.DOCUMENT_NO_TEXT_LAYER,
                    "PDF 无可提取文本（疑似扫描件，云端识别未启用或未识别出内容；开启后可重新解析）");
        }
        // 质量门必须按「补扫合并后的块」求值：OCR 补上文本后再说「未抽取到文本层」就自相矛盾。
        // 放在最前面，保证质量结论先于补扫过程日志，读 warnings 时先看到“结果如何”。
        warnings.addAll(0, qualityGate.evaluate(blocks, probe.pages(), probe.imageCoverage()));

        String strategy = base.kind().name()
                + (usedMineru ? "+MINERU" : "")
                + (supplement.usedOcr() ? "+OCR" : "")
                + (supplement.usedVlm() ? "+PRECISE" : "");
        int parseMs = (int) (System.currentTimeMillis() - startedAt);
        log.info("[knowledge] PDF 解析完成 strategy={} base={} pages={} charsPerPage={} parseMs={} warnings={}",
                strategy, base.kind(), probe.pages(), Math.round(probe.charsPerPage()), parseMs, warnings.size());
        return new ParsedDocument("pdf", probe.pages(), blocks, strategy, parseMs, warnings);
    }

    // ------------------------------------------------------------------
    // 策略路由
    // ------------------------------------------------------------------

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
    private PdfStrategyResult run(PdfStrategyKind chosen, PdfProbe probe, byte[] pdfBytes,
                                  List<String> warnings) {
        PdfParserStrategy strategy = strategies.get(chosen);
        if (strategy == null) {
            if (chosen != PdfStrategyKind.FAST && strategies.containsKey(PdfStrategyKind.FAST)) {
                warnings.add(chosen + " 策略未装配，已降级为 FAST");
                return strategies.get(PdfStrategyKind.FAST).parse(probe, pdfBytes);
            }
            throw new BusinessException(ErrorCode.DOCUMENT_PARSE_FAILED, "PDF 解析策略未装配：" + chosen);
        }
        try {
            return strategy.parse(probe, pdfBytes);
        } catch (RuntimeException e) {
            if (chosen == PdfStrategyKind.FAST) {
                throw e;
            }
            // 降级不是失败：Python 服务挂了不应该让整篇文档入不了库
            log.warn("[knowledge] PDF 策略 {} 失败，降级 FAST：{}", chosen, e.getMessage());
            warnings.add(chosen + " 策略失败，已降级为 FAST：" + e.getMessage());
            return strategies.get(PdfStrategyKind.FAST).parse(probe, pdfBytes);
        }
    }

    // ------------------------------------------------------------------
    // 文档级 MinerU 兜底
    // ------------------------------------------------------------------

    /**
     * 触发条件：MinerU 已启用，且「完全没有文本层」或「低质量页占比 ≥ 阈值」。
     *
     * <p>为什么放在补扫之前：MinerU 输出整篇结构化块，是替换语义；
     * 先跑 OCR/VLM 再整篇替换等于白花钱，还可能让两套结果混在一起。
     */
    private boolean shouldUseMineru(List<DocBlock> blocks, PdfProbe probe) {
        if (!properties.getMineru().isEnabled()) {
            // 全局开关在编排层兜底判断：不能只依赖客户端的 available()（测试替身/未来实现可能不检查配置）
            return false;
        }
        if (mineruClient.isEmpty() || !mineruClient.get().available() || probe.pages() <= 0) {
            return false;
        }
        if (probe.textless()) {
            return true;
        }
        double ratio = lowQualityPageRatio(blocks, probe.pages());
        return ratio >= properties.getMineru().getLowQualityRatio();
    }

    /** 每页字符数低于扫描阈值的页占比 */
    private double lowQualityPageRatio(List<DocBlock> blocks, int pages) {
        Map<Integer, Integer> chars = new HashMap<>();
        for (DocBlock block : blocks) {
            if (block.page() != null) {
                chars.merge(block.page(), block.text().length(), Integer::sum);
            }
        }
        double threshold = properties.getDetect().getScanCharsPerPage();
        int low = 0;
        for (int page = 1; page <= pages; page++) {
            if (chars.getOrDefault(page, 0) < threshold) {
                low++;
            }
        }
        return pages == 0 ? 0D : (double) low / pages;
    }

    // ------------------------------------------------------------------
    // 页级云端补扫（OCR → VLM）
    // ------------------------------------------------------------------

    private record Supplement(List<DocBlock> blocks, boolean usedOcr, boolean usedVlm) {
    }

    private Supplement supplement(List<DocBlock> base, PdfProbe probe, ParseConfig config,
                                  byte[] pdfBytes, List<String> warnings, long deadline) {
        boolean ocrAllowed = config != null && config.cloudOcr();
        boolean vlmAllowed = config != null && config.cloudVlm();
        if ((!ocrAllowed && !vlmAllowed) || probe.pages() <= 0) {
            return new Supplement(base, false, false);
        }

        double threshold = properties.getDetect().getScanCharsPerPage();
        List<DocBlock> current = base;
        boolean usedOcr = false;
        boolean usedVlm = false;
        List<Integer> lowConfidencePages = new ArrayList<>();

        if (ocrAllowed) {
            if (ocrClient.isEmpty() || !ocrClient.get().available()) {
                warnings.add("已允许云端识别，但 OCR 客户端未配置，跳过");
            } else if (System.currentTimeMillis() >= deadline) {
                warnings.add("解析增强总预算已用尽，跳过 OCR");
            } else {
                List<Integer> pages = pagesBelow(current, probe.pages(), threshold,
                        properties.getOcr().getMaxPagesPerDoc());
                if (!pages.isEmpty()) {
                    try {
                        List<CloudOcrClient.OcrPage> recognized = ocrClient.get().recognize(pdfBytes, pages);
                        List<DocBlock> blocks = ocrBlocks(recognized);
                        if (!blocks.isEmpty()) {
                            // 稀疏页原本已有少量文字，OCR 会整页重出：先去重再追加，避免同一内容进两次切片
                            current = mergeByPageDedup(current, blocks, probe.pages(), threshold, warnings);
                            usedOcr = true;
                            warnings.add("云端 OCR 补充识别 " + pages.size() + " 页");
                            lowConfidencePages = lowConfidencePages(recognized);
                            if (!lowConfidencePages.isEmpty()) {
                                warnings.add("OCR 置信度偏低 " + lowConfidencePages.size()
                                        + " 页（<" + properties.getOcr().getMinConfidence()
                                        + "），交给视觉模型兜底");
                            }
                        } else {
                            warnings.add("云端 OCR 未识别出内容（" + pages.size() + " 页）");
                        }
                    } catch (RuntimeException e) {
                        log.warn("[knowledge] 云端 OCR 失败：{}", e.getMessage());
                        warnings.add("云端 OCR 失败，已保留原文：" + e.getMessage());
                    }
                }
            }
        }

        if (vlmAllowed) {
            Long vlmModelId = config.vlmModelConfigId();
            if (vlmModelId == null || vlmModelId <= 0) {
                // 只认库级选择：没选模型就不启用，不猜、不回落全局默认
                warnings.add("已开启视觉模型兜底但未选择视觉模型，跳过");
            } else if (vlmClient.isEmpty() || !vlmClient.get().available()) {
                warnings.add("已允许视觉模型兜底，但客户端未配置，跳过");
            } else if (System.currentTimeMillis() >= deadline) {
                warnings.add("解析增强总预算已用尽，跳过视觉模型");
            } else {
                // 不再要求「OCR 成功过」：OCR 完全失败时恰好是最需要兜底的场景，
                // 只要该页合并后仍低于阈值就交给 VLM；OCR 低置信页即使字数够也一起升级。
                int cap = Math.max(1, properties.getVlm().getMaxPagesPerDoc());
                List<Integer> pages = new ArrayList<>(pagesBelow(current, probe.pages(), threshold, cap));
                for (Integer page : lowConfidencePages) {
                    if (!pages.contains(page)) {
                        pages.add(page);
                    }
                }
                if (pages.size() > cap) {
                    pages = new ArrayList<>(pages.subList(0, cap));
                }
                if (!pages.isEmpty()) {
                    try {
                        List<CloudVlmClient.VlmPage> described =
                                vlmClient.get().describe(pdfBytes, pages, vlmModelId);
                        List<DocBlock> blocks = vlmBlocks(described);
                        if (!blocks.isEmpty()) {
                            current = mergeByPage(current, blocks, probe.pages());
                            usedVlm = true;
                            warnings.add("视觉模型补充识别 " + pages.size() + " 页");
                        } else {
                            warnings.add("视觉模型未产出内容（" + pages.size() + " 页）");
                        }
                    } catch (RuntimeException e) {
                        log.warn("[knowledge] 视觉模型兜底失败：{}", e.getMessage());
                        warnings.add("视觉模型兜底失败，已保留现有结果：" + e.getMessage());
                    }
                }
            }
        }
        return new Supplement(current, usedOcr, usedVlm);
    }

    /** OCR 平均置信度低于阈值的页（0 表示厂商未返回置信度，不参与判断） */
    private List<Integer> lowConfidencePages(List<CloudOcrClient.OcrPage> recognized) {
        double min = properties.getOcr().getMinConfidence();
        if (min <= 0D) {
            return List.of();
        }
        return recognized.stream()
                .filter(page -> page.confidence() > 0D && page.confidence() < min)
                .map(CloudOcrClient.OcrPage::page)
                .distinct()
                .toList();
    }

    /** 每页有效字符数（按块文本累加）低于阈值的页，按上限截断 */
    private static List<Integer> pagesBelow(List<DocBlock> blocks, int pages,
                                            double threshold, int cap) {
        if (cap <= 0) {
            // 0 表示该档关闭（未配置时不至于被 Math.max(1) 悄悄放行 1 页）
            return List.of();
        }
        Map<Integer, Integer> chars = new HashMap<>();
        for (DocBlock block : blocks) {
            if (block.page() != null) {
                chars.merge(block.page(), block.text().length(), Integer::sum);
            }
        }
        List<Integer> result = new ArrayList<>();
        for (int page = 1; page <= pages && result.size() < cap; page++) {
            if (chars.getOrDefault(page, 0) < threshold) {
                result.add(page);
            }
        }
        return result;
    }

    /**
     * 补扫结果合并（带去重）：稀疏页原本已有少量文字，OCR 会整页重出。
     *
     * <p>只在该页「原有字符数 &lt; 阈值」且「原块文本被补扫文本包含」时删除原块——
     * 这种块一定是同一段内容的低质量版本。混有正文的块不满足包含关系，会保留。
     */
    private static List<DocBlock> mergeByPageDedup(List<DocBlock> base, List<DocBlock> supplement,
                                                   int pages, double threshold, List<String> warnings) {
        Map<Integer, Long> baseChars = new HashMap<>();
        for (DocBlock block : base) {
            if (block.page() != null) {
                baseChars.merge(block.page(), (long) block.text().length(), Long::sum);
            }
        }
        Map<Integer, String> supplementText = new HashMap<>();
        for (DocBlock block : supplement) {
            if (block.page() != null) {
                supplementText.merge(block.page(), normalize(block.text()), (left, right) -> left + "\n" + right);
            }
        }

        Map<Integer, List<DocBlock>> baseByPage = new TreeMap<>();
        Map<Integer, List<DocBlock>> addByPage = new TreeMap<>();
        List<DocBlock> result = new ArrayList<>();
        int removed = 0;
        for (DocBlock block : base) {
            if (block.page() == null) {
                result.add(block);
                continue;
            }
            String pageText = supplementText.get(block.page());
            String normalized = normalize(block.text());
            boolean duplicated = pageText != null
                    && block.type() == BlockType.PARAGRAPH
                    && baseChars.getOrDefault(block.page(), 0L) < (long) threshold
                    && normalized.length() >= 4
                    && pageText.contains(normalized);
            if (duplicated) {
                removed++;
                continue;
            }
            baseByPage.computeIfAbsent(block.page(), key -> new ArrayList<>()).add(block);
        }
        for (DocBlock block : supplement) {
            if (block.page() != null) {
                addByPage.computeIfAbsent(block.page(), key -> new ArrayList<>()).add(block);
            }
        }
        for (int page = 1; page <= pages; page++) {
            result.addAll(baseByPage.getOrDefault(page, List.of()));
            result.addAll(addByPage.getOrDefault(page, List.of()));
        }
        if (removed > 0) {
            warnings.add("已移除 " + removed + " 个与补扫内容重复的文本块");
        }
        return result;
    }

    private static String normalize(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").trim();
    }

    private static List<DocBlock> ocrBlocks(List<CloudOcrClient.OcrPage> pages) {
        List<DocBlock> blocks = new ArrayList<>();
        for (CloudOcrClient.OcrPage page : pages) {
            String text = page.text() == null ? "" : page.text().strip();
            if (!text.isEmpty()) {
                blocks.add(DocBlock.paragraph(text, page.page()));
            }
        }
        return blocks;
    }

    private static List<DocBlock> vlmBlocks(List<CloudVlmClient.VlmPage> pages) {
        List<DocBlock> blocks = new ArrayList<>();
        for (CloudVlmClient.VlmPage page : pages) {
            String text = page.text() == null ? "" : page.text().strip();
            if (!text.isEmpty()) {
                blocks.add(DocBlock.paragraph(text, page.page()));
            }
        }
        return blocks;
    }

    /** 按页合并：原有块在前，补扫块在后（保持页码顺序，切片可继续用页码溯源） */
    private static List<DocBlock> mergeByPage(List<DocBlock> base, List<DocBlock> supplement, int pages) {
        Map<Integer, List<DocBlock>> baseByPage = new TreeMap<>();
        Map<Integer, List<DocBlock>> addByPage = new TreeMap<>();
        List<DocBlock> result = new ArrayList<>();
        for (DocBlock block : base) {
            if (block.page() == null) {
                result.add(block);
            } else {
                baseByPage.computeIfAbsent(block.page(), key -> new ArrayList<>()).add(block);
            }
        }
        for (DocBlock block : supplement) {
            if (block.page() == null) {
                continue;
            }
            addByPage.computeIfAbsent(block.page(), key -> new ArrayList<>()).add(block);
        }
        for (int page = 1; page <= pages; page++) {
            result.addAll(baseByPage.getOrDefault(page, List.of()));
            result.addAll(addByPage.getOrDefault(page, List.of()));
        }
        return result;
    }
}