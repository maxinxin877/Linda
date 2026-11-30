package com.minicoze.server.knowledge.parser.pdf;

import com.minicoze.server.knowledge.parser.BlockType;
import com.minicoze.server.knowledge.parser.DocBlock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Standard 策略（Phase 1）：版面/表格识别。
 *
 * <p>做法：用探测出的文本判断「表格候选页」→ 把候选页交给 pdfplumber 子服务 →
 * 识别出的表格转成 {@link DocBlock#table} 块（markdown 行），插在该页原有块之后。
 *
 * <p>为什么只追加不替换：文本层里的表格内容与识别结果会重复，但**丢内容的代价更大**
 * （可能把真正的正文当表格行删掉）。重复由切片的原子块机制 + 检索去重兜底；
 * 失败/识别不到表格时保持原块并记 warning。
 *
 * <p>候选页判定是廉价的启发式（每页 ≥3 行出现「多空格分栏 / 制表符 / 竖线」）：
 * 宁可多送几页，也不为了精确判定引入版面分析。
 */
@Component
public class StandardPdfStrategy implements PdfParserStrategy {

    private static final Logger log = LoggerFactory.getLogger(StandardPdfStrategy.class);

    private final PdfTableClient tableClient;
    private final PdfParseProperties properties;

    public StandardPdfStrategy(PdfTableClient tableClient, PdfParseProperties properties) {
        this.tableClient = tableClient;
        this.properties = properties;
    }

    @Override
    public PdfStrategyKind kind() {
        return PdfStrategyKind.STANDARD;
    }

    @Override
    public boolean supports(PdfProbe probe) {
        return tableClient.available()
                && probe.pages() > 0
                && !probe.textless()
                && !candidatePages(probe).isEmpty();
    }

    @Override
    public PdfStrategyResult parse(PdfProbe probe, byte[] pdfBytes) {
        List<Integer> candidates = candidatePages(probe);
        int limit = Math.max(1, properties.getTableService().getMaxPagesPerCall());
        if (candidates.size() > limit) {
            candidates = new ArrayList<>(candidates.subList(0, limit));
        }

        PdfTableClient.TableExtraction extraction = tableClient.extract(pdfBytes, candidates);
        if (extraction.tables().isEmpty()) {
            List<String> warnings = new ArrayList<>(extraction.warnings());
            warnings.add("Standard：候选页未识别出表格，已保留原文");
            log.info("[knowledge] Standard 未识别出表格，保留原文 pages={}", candidates.size());
            return new PdfStrategyResult(PdfStrategyKind.STANDARD, probe.blocks(), warnings);
        }

        List<String> warnings = new ArrayList<>(extraction.warnings());
        List<DocBlock> merged = merge(probe.blocks(), probe.pages(), extraction.tables(), warnings);
        log.info("[knowledge] Standard 合并表格 tables={} pages={} warnings={}",
                extraction.tables().size(), candidates.size(), warnings.size());
        return new PdfStrategyResult(PdfStrategyKind.STANDARD, merged, warnings);
    }

    /** 候选页：每页至少 3 行带「多空格分栏 / 制表符 / 竖线」 */
    List<Integer> candidatePages(PdfProbe probe) {
        Map<Integer, StringBuilder> byPage = new TreeMap<>();
        for (DocBlock block : probe.blocks()) {
            if (block.page() == null) {
                continue;
            }
            byPage.computeIfAbsent(block.page(), key -> new StringBuilder())
                    .append(block.text()).append('\n');
        }
        List<Integer> pages = new ArrayList<>();
        for (Map.Entry<Integer, StringBuilder> entry : byPage.entrySet()) {
            if (looksTabular(entry.getValue().toString())) {
                pages.add(entry.getKey());
            }
        }
        return pages;
    }

    /** 启发式：一行里出现两个以上连续空格（列间隙）、制表符或竖线，多半是表格式排版 */
    static boolean looksTabular(String text) {
        int hits = 0;
        for (String line : text.split("\n")) {
            if (line.contains("|") || line.contains("\t") || line.matches(".*\\S {2,}\\S.*")) {
                hits++;
            }
        }
        return hits >= 3;
    }

    /**
     * 按页合并：该页原有块在前，表格块在后（保证页码与阅读顺序不被打乱）。
     *
     * <p>去重规则：如果某个段落块里的**每一行**都能对上该页表格的某一行，说明它就是
     * PDF 文本层抽出来的表格文本，删掉它避免同一份内容进两次切片。
     * 只删「整块都是表格行」的块：块里混有正文时一律保留（宁可重复，不误删正文）。
     */
    private List<DocBlock> merge(List<DocBlock> blocks, int pages,
                                 List<PdfTableClient.TablePage> tables, List<String> warnings) {
        Map<Integer, List<DocBlock>> tableBlocks = new TreeMap<>();
        Map<Integer, Set<String>> tableRowKeys = new TreeMap<>();
        for (PdfTableClient.TablePage table : tables) {
            tableBlocks.computeIfAbsent(table.page(), key -> new ArrayList<>())
                    .add(DocBlock.table(renderMarkdown(table.rows()), table.page()));
            for (List<String> row : table.rows()) {
                String key = normalizeRow(row);
                if (!key.isEmpty()) {
                    tableRowKeys.computeIfAbsent(table.page(), k -> new HashSet<>()).add(key);
                }
            }
        }

        Map<Integer, List<DocBlock>> pageBlocks = new TreeMap<>();
        List<DocBlock> result = new ArrayList<>();
        for (DocBlock block : blocks) {
            if (block.page() == null) {
                result.add(block);
            } else {
                pageBlocks.computeIfAbsent(block.page(), key -> new ArrayList<>()).add(block);
            }
        }

        int removed = 0;
        for (int page = 1; page <= pages; page++) {
            Set<String> rows = tableRowKeys.getOrDefault(page, Set.of());
            for (DocBlock block : pageBlocks.getOrDefault(page, List.of())) {
                if (!rows.isEmpty() && duplicatedByTable(block, rows)) {
                    removed++;
                    continue;
                }
                result.add(block);
            }
            result.addAll(tableBlocks.getOrDefault(page, List.of()));
        }
        if (removed > 0) {
            warnings.add("已移除 " + removed + " 个与表格重复的文本块");
        }
        return result;
    }

    /** 整块都是表格行才算重复；块里只要有一行不像表格（比如正文），整块保留 */
    private static boolean duplicatedByTable(DocBlock block, Set<String> rows) {
        if (block.type() != BlockType.PARAGRAPH) {
            return false;
        }
        boolean sawContent = false;
        for (String line : block.text().split("\n")) {
            String key = normalizeLine(line);
            if (key.isEmpty()) {
                continue;
            }
            sawContent = true;
            if (!rows.contains(key)) {
                return false;
            }
        }
        return sawContent;
    }

    /** 行 → 归一化键：多空格/制表符压成一个空格，便于与文本层的行比对 */
    private static String normalizeRow(List<String> row) {
        return String.join(" ", row).replaceAll("\\s+", " ").trim();
    }

    private static String normalizeLine(String line) {
        return line.replaceAll("\\s+", " ").trim();
    }

    /** 行 × 列 → GFM 管道表；单元格里的竖线与换行必须转义，否则会破坏表格结构 */
    static String renderMarkdown(List<List<String>> rows) {
        int cols = rows.stream().mapToInt(List::size).max().orElse(0);
        if (cols == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        appendRow(sb, rows.get(0), cols);
        sb.append('|');
        for (int i = 0; i < cols; i++) {
            sb.append(" --- |");
        }
        sb.append('\n');
        for (int r = 1; r < rows.size(); r++) {
            appendRow(sb, rows.get(r), cols);
        }
        return sb.toString();
    }

    private static void appendRow(StringBuilder sb, List<String> row, int cols) {
        sb.append('|');
        for (int i = 0; i < cols; i++) {
            String cell = i < row.size() ? row.get(i) : "";
            sb.append(' ')
                    .append(cell.replace("|", "\\|").replace("\n", " ").replace("\r", " "))
                    .append(" |");
        }
        sb.append('\n');
    }
}