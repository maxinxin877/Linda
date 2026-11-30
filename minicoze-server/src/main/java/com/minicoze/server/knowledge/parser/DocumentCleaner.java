package com.minicoze.server.knowledge.parser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 内容清洗：解析之后、切分之前的可插拔一步。
 *
 * 四条规则：
 * - 文本规范化（全局开关，默认开）：NBSP/全角空格归一、零宽/软连字符剔除、
 *   连续空白压缩。只改块文本，不改类型与页码；CODE 块跳过（缩进有语义）。
 * - 页眉页脚：跨页重复出现的首/尾短行。只有 PDF 有效 —— 只有 PDF 的块带页码，
 *   才有「跨页」这个概念；docx/md/txt 无页边界，该规则对它们不生效。
 * - 页码：行内容是纯数字 / 第N页 / 第N页 共M页 / Page N / Page N of M / N/M / 页码:N。
 * - 重复块：归一化（去空白 + 小写）后出现 ≥3 次且长度 ≥8，只留首次；
 *   TABLE/CODE 是原子块不参与，避免删掉结构。
 *
 * 清洗只删块/改文本，不改块页码 —— 页码是切片溯源的依据，不能被清洗动。
 * 删除数量通过 {@link CleanResult} 返回，便于写进 parse_warnings 形成可观测性。
 */
@Component
public class DocumentCleaner {

    /** 页码行的多种形态；整行匹配才删，避免误删正文里的比值/编号 */
    private static final Pattern PAGE_NUMBER = Pattern.compile(
            "^\\s*(?:"
                    + "\\d{1,4}"
                    + "|第\\s*\\d+\\s*[页頁](?:\\s*[,，]?\\s*共\\s*\\d+\\s*[页頁])?"
                    + "|共\\s*\\d+\\s*[页頁]"
                    + "|[Pp]age\\s*\\d+(?:\\s*(?:of|/)\\s*\\d+)?"
                    + "|\\d{1,4}\\s*/\\s*\\d{1,4}"
                    + "|页码\\s*[:：]\\s*\\d+"
                    + "|-\\s*\\d{1,4}\\s*-"
                    + ")\\s*$");

    /** 归一化后重复次数达到该值才算重复块 */
    private static final int DUPLICATE_THRESHOLD = 3;

    /** 参与去重的最短长度：太短的「注意事项 / 续表」是正文里合法的重复 */
    private static final int DUPLICATE_MIN_LENGTH = 8;

    /** 页眉页脚的最长行数：超过这个长度就不是页眉页脚，是正文 */
    private static final int HEADER_MAX_LENGTH = 60;

    /** 判定为页眉/页脚的比例：出现在这个比例的页面首/尾才算 */
    private static final double HEADER_PAGE_RATIO = 0.5D;

    /** 是否做文本规范化；默认开（NBSP/零宽字符是纯噪声） */
    private final boolean normalizeText;

    /** 测试/非 Spring 场景：默认开启规范化 */
    public DocumentCleaner() {
        this(true);
    }

    @Autowired
    public DocumentCleaner(
            @Value("${minicoze.knowledge.clean.normalize-text:true}") boolean normalizeText) {
        this.normalizeText = normalizeText;
    }

    /**
     * 清洗并返回删除统计。
     *
     * @param blocks 原始块序列
     * @param config 解析配置；null 视为全关（但全局规范化仍生效）
     */
    public CleanResult cleanWithStats(List<DocBlock> blocks, ParseConfig config) {
        if (blocks == null || blocks.isEmpty()) {
            return new CleanResult(List.of(), 0, 0, 0, 0);
        }
        List<DocBlock> result = blocks;
        int normalized = 0;
        if (normalizeText) {
            NormalizeResult normalizedResult = normalizeBlocks(result);
            result = normalizedResult.blocks();
            normalized = normalizedResult.changed();
        }
        if (config == null) {
            return new CleanResult(result, 0, 0, 0, normalized);
        }
        int removedPageNumbers = 0;
        if (config.removePageNumbers()) {
            FilterResult filtered = removePageNumbers(result);
            result = filtered.blocks();
            removedPageNumbers = filtered.removed();
        }
        int removedDuplicates = 0;
        if (config.removeDuplicateBlocks()) {
            FilterResult filtered = removeDuplicateBlocks(result);
            result = filtered.blocks();
            removedDuplicates = filtered.removed();
        }
        int removedHeaders = 0;
        if (config.removeHeaderFooter()) {
            FilterResult filtered = removeHeaderFooter(result);
            result = filtered.blocks();
            removedHeaders = filtered.removed();
        }
        return new CleanResult(result, removedPageNumbers, removedDuplicates, removedHeaders, normalized);
    }

    /**
     * 兼容入口：只返回块序列（预览等不关心统计的调用方使用）。
     */
    public List<DocBlock> clean(List<DocBlock> blocks, ParseConfig config) {
        return cleanWithStats(blocks, config).blocks();
    }

    /** 清洗结果与删除统计 */
    public record CleanResult(List<DocBlock> blocks,
                              int removedPageNumbers,
                              int removedDuplicates,
                              int removedHeaders,
                              int normalizedBlocks) {
    }

    private record FilterResult(List<DocBlock> blocks, int removed) {
    }

    private record NormalizeResult(List<DocBlock> blocks, int changed) {
    }

    // ------------------------------------------------------------------
    // 规范化
    // ------------------------------------------------------------------

    /**
     * 文本规范化：只处理噪声字符，不动语义。
     *
     * 刻意不做的事：全角标点转半角、中文标点替换、繁简转换 —— 都会改变检索命中的写法。
     */
    private NormalizeResult normalizeBlocks(List<DocBlock> blocks) {
        List<DocBlock> result = new ArrayList<>(blocks.size());
        int changed = 0;
        for (DocBlock block : blocks) {
            if (block.type() == BlockType.CODE) {
                // 代码缩进有语义，不压缩空白；只清 NBSP/零宽这类纯噪声
                String text = stripInvisible(block.text());
                if (!text.equals(block.text())) {
                    result.add(new DocBlock(block.type(), text, block.level(), block.page()));
                    changed++;
                } else {
                    result.add(block);
                }
                continue;
            }
            String text = normalizeWhitespace(block.text());
            if (!text.equals(block.text())) {
                result.add(new DocBlock(block.type(), text, block.level(), block.page()));
                changed++;
            } else {
                result.add(block);
            }
        }
        return new NormalizeResult(result, changed);
    }

    /** 去掉不可见字符（零宽、软连字符、BOM）并把 NBSP/全角空格替换成普通空格 */
    private static String stripInvisible(String text) {
        if (text == null) {
            return "";
        }
        return text.replace('\u00A0', ' ')
                .replace('\u3000', ' ')
                .replace("\u00AD", "")
                .replaceAll("[\\u200B\\u200C\\u200D\\uFEFF]", "");
    }

    /** 在 stripInvisible 基础上压缩连续空白（保留换行） */
    private static String normalizeWhitespace(String text) {
        String cleaned = stripInvisible(text);
        // 控制字符（保留换行/制表）
        cleaned = cleaned.replaceAll("[\\p{Cntrl}&&[^\\n\\r\\t]]", "");
        // 水平空白压成一个空格
        cleaned = cleaned.replaceAll("[ \\t\\x0B\\f]+", " ");
        // 行尾空白去掉
        cleaned = cleaned.replaceAll("(?m)[ \\t]+$", "");
        return cleaned.strip();
    }

    // ------------------------------------------------------------------
    // 规则
    // ------------------------------------------------------------------

    /** 去掉整行都是页码的块 */
    private FilterResult removePageNumbers(List<DocBlock> blocks) {
        List<DocBlock> result = new ArrayList<>(blocks.size());
        int removed = 0;
        for (DocBlock block : blocks) {
            if (block.type() == BlockType.PARAGRAPH && PAGE_NUMBER.matcher(block.text()).matches()) {
                removed++;
                continue;
            }
            result.add(block);
        }
        return new FilterResult(result, removed);
    }

    /**
     * 去掉重复块：归一化文本出现 ≥3 次的，只留首次。
     *
     * 用「先数再删」而不是「边走边删」：阈值是 3，
     * 第三次出现才知道前两次不是偶然。
     * 短文本（<8）不参与：正文里「注意事项」这类合法重复不该被删。
     */
    private FilterResult removeDuplicateBlocks(List<DocBlock> blocks) {
        Map<String, Integer> counts = new HashMap<>();
        for (DocBlock block : blocks) {
            if (block.type() != BlockType.PARAGRAPH) {
                continue;
            }
            String key = normalize(block.text());
            if (key.length() < DUPLICATE_MIN_LENGTH) {
                continue;
            }
            counts.merge(key, 1, Integer::sum);
        }
        Set<String> seen = new HashSet<>();
        List<DocBlock> result = new ArrayList<>(blocks.size());
        int removed = 0;
        for (DocBlock block : blocks) {
            String key = normalize(block.text());
            boolean candidate = block.type() == BlockType.PARAGRAPH
                    && key.length() >= DUPLICATE_MIN_LENGTH
                    && counts.getOrDefault(key, 0) >= DUPLICATE_THRESHOLD;
            if (candidate && !seen.add(key)) {
                removed++;
                continue;
            }
            result.add(block);
        }
        return new FilterResult(result, removed);
    }

    /**
     * 去掉页眉页脚：跨页重复出现的首/尾短行。
     *
     * 只有带页码的块（PDF）才处理：无页边界时「跨页重复」无从判定，
     * 硬做会误删正文里合法的重复首行。
     *
     * 判定：某行在 ≥50% 的页上作为「该页首行或尾行」出现 → 判为页眉/页脚。
     */
    private FilterResult removeHeaderFooter(List<DocBlock> blocks) {
        boolean paged = blocks.stream().anyMatch(block -> block.page() != null);
        if (!paged) {
            return new FilterResult(blocks, 0);
        }
        Map<Integer, String> firstOfPage = new HashMap<>();
        Map<Integer, String> lastOfPage = new HashMap<>();
        for (DocBlock block : blocks) {
            Integer page = block.page();
            if (page == null || block.type() != BlockType.PARAGRAPH) {
                continue;
            }
            firstOfPage.putIfAbsent(page, block.text());
            lastOfPage.put(page, block.text());
        }
        int totalPages = firstOfPage.size();
        if (totalPages < 2) {
            return new FilterResult(blocks, 0);
        }
        Map<String, Integer> edgeCounts = new HashMap<>();
        for (String text : firstOfPage.values()) {
            edgeCounts.merge(text, 1, Integer::sum);
        }
        for (String text : lastOfPage.values()) {
            edgeCounts.merge(text, 1, Integer::sum);
        }
        int threshold = Math.max(1, (int) Math.ceil(totalPages * HEADER_PAGE_RATIO));
        Set<String> removable = new HashSet<>();
        for (Map.Entry<String, Integer> entry : edgeCounts.entrySet()) {
            if (entry.getValue() >= threshold && entry.getKey().length() <= HEADER_MAX_LENGTH) {
                removable.add(entry.getKey());
            }
        }
        if (removable.isEmpty()) {
            return new FilterResult(blocks, 0);
        }
        List<DocBlock> result = new ArrayList<>(blocks.size());
        int removed = 0;
        for (DocBlock block : blocks) {
            if (block.type() == BlockType.PARAGRAPH && removable.contains(block.text())) {
                removed++;
                continue;
            }
            result.add(block);
        }
        return new FilterResult(result, removed);
    }

    /** 归一化：去所有空白 + 转小写（用于重复判定） */
    private String normalize(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            if (!Character.isWhitespace(c)) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }
}