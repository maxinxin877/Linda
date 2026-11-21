package com.minicoze.server.knowledge.parser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 内容清洗：解析之后、切分之前的可插拔一步。
 *
 * 三条规则，各自独立开关：
 * - 页眉页脚：跨页重复出现的首/尾短行。只有 PDF 有效 —— 只有 PDF 的块带页码，
 *   才有「跨页」这个概念；docx/md/txt 无页边界，该规则对它们不生效
 *   （不报错，也不静默删内容）。
 * - 页码：行内容是纯数字 / 第N页 / Page N / - N -。行级正则，全格式有效。
 * - 重复块：归一化（去空白 + 小写）后出现 ≥3 次，只留首次。
 *   阈值取 3 而不是 2：两处相同的短句很可能是正文里的合法重复。
 *
 * 清洗只删块，不改块类型与页码 —— 页码是切片溯源的依据，不能被清洗动。
 */
@Component
public class DocumentCleaner {

    /** 页码行的四种形态 */
    private static final Pattern PAGE_NUMBER = Pattern.compile(
            "^\\s*(?:\\d+|[第\\s]*\\d+\\s*[页頁]|[Pp]age\\s*\\d+|-\\s*\\d+\\s*-)\\s*$");

    /** 归一化后重复次数达到该值才算重复块 */
    private static final int DUPLICATE_THRESHOLD = 3;

    /** 页眉页脚的最长行数：超过这个长度就不是页眉页脚，是正文 */
    private static final int HEADER_MAX_LENGTH = 60;

    /** 判定为页眉/页脚的比例：出现在这个比例的页面首/尾才算 */
    private static final double HEADER_PAGE_RATIO = 0.5D;

    /**
     * 清洗块序列。
     *
     * @param blocks 原始块序列
     * @param config 解析配置；null 视为全关
     * @return 清洗后的块序列（未开启任何规则时返回原列表）
     */
    public List<DocBlock> clean(List<DocBlock> blocks, ParseConfig config) {
        if (blocks == null || blocks.isEmpty() || config == null) {
            return blocks == null ? List.of() : blocks;
        }
        List<DocBlock> result = new ArrayList<>(blocks);
        if (config.removePageNumbers()) {
            result = removePageNumbers(result);
        }
        if (config.removeDuplicateBlocks()) {
            result = removeDuplicateBlocks(result);
        }
        if (config.removeHeaderFooter()) {
            result = removeHeaderFooter(result);
        }
        return result;
    }

    /** 去掉整行都是页码的块 */
    private List<DocBlock> removePageNumbers(List<DocBlock> blocks) {
        List<DocBlock> result = new ArrayList<>(blocks.size());
        for (DocBlock block : blocks) {
            if (block.type() == BlockType.PARAGRAPH && PAGE_NUMBER.matcher(block.text()).matches()) {
                continue;
            }
            result.add(block);
        }
        return result;
    }

    /**
     * 去掉重复块：归一化文本出现 ≥3 次的，只留首次。
     *
     * 用「先数再删」而不是「边走边删」：阈值是 3，
     * 第三次出现才知道前两次不是偶然。
     */
    private List<DocBlock> removeDuplicateBlocks(List<DocBlock> blocks) {
        Map<String, Integer> counts = new HashMap<>();
        for (DocBlock block : blocks) {
            String key = normalize(block.text());
            if (key.isEmpty()) {
                continue;
            }
            counts.merge(key, 1, Integer::sum);
        }
        Set<String> seen = new HashSet<>();
        List<DocBlock> result = new ArrayList<>(blocks.size());
        for (DocBlock block : blocks) {
            String key = normalize(block.text());
            if (!key.isEmpty() && counts.getOrDefault(key, 0) >= DUPLICATE_THRESHOLD) {
                if (!seen.add(key)) {
                    continue;
                }
            }
            result.add(block);
        }
        return result;
    }

    /**
     * 去掉页眉页脚：跨页重复出现的首/尾短行。
     *
     * 只有带页码的块（PDF）才处理：无页边界时「跨页重复」无从判定，
     * 硬做会误删正文里合法的重复首行。
     *
     * 判定：某行在 ≥50% 的页上作为「该页首行或尾行」出现 → 判为页眉/页脚。
     */
    private List<DocBlock> removeHeaderFooter(List<DocBlock> blocks) {
        boolean paged = blocks.stream().anyMatch(block -> block.page() != null);
        if (!paged) {
            return blocks;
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
            return blocks;
        }
        // 统计「作为页首/页尾出现」的短行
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
            return blocks;
        }
        List<DocBlock> result = new ArrayList<>(blocks.size());
        for (DocBlock block : blocks) {
            if (block.type() == BlockType.PARAGRAPH && removable.contains(block.text())) {
                continue;
            }
            result.add(block);
        }
        return result;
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
