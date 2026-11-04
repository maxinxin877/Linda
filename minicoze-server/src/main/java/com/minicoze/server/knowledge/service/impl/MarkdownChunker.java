package com.minicoze.server.knowledge.service.impl;

import com.vladsch.flexmark.ast.FencedCodeBlock;
import com.vladsch.flexmark.ast.Heading;
import com.vladsch.flexmark.ast.IndentedCodeBlock;
import com.vladsch.flexmark.ext.tables.TableBlock;
import com.vladsch.flexmark.ext.tables.TablesExtension;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.ast.Document;
import com.vladsch.flexmark.util.ast.Node;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Markdown 结构感知切片。
 *
 * <p>正文从原始 md 源码按 AST 节点的 offset 截取，不走渲染器：渲染会丢掉链接 URL、
 * 代码块缩进和表格结构，切片正文再交给 embedding 就已经失真了。
 *
 * <p>切分规则：标题是硬边界（每个标题自带完整标题链作为上下文），代码块与表格是原子块
 * （不跨块切断，超长按行切开并标「（续）」），其余按段落累积到字符上限。
 *
 * <p>原子块的判定递归下沉到容器（列表、引用）里面：容器区间按原子块切开，
 * 列表里的围栏代码块同样不会被拦腰截断。
 *
 * <p>标题链本身也计入 chunk 长度，所以标题链有上限（MAX_CHAIN），超长标题会被截短，
 * 保证任何 chunk 都不超过 CHUNK_SIZE。
 */
@Component
public class MarkdownChunker {

    /** 单个 chunk 的字符上限（含标题链前缀），与 TextChunker.CHUNK_SIZE 对齐 */
    public static final int CHUNK_SIZE = TextChunker.CHUNK_SIZE;

    /** 超长块被切开后，续块的前缀标记 */
    private static final String CONTINUATION = "（续）";

    /** 标题链最多占多少字符：至少要给正文留 MIN_BODY 的预算，否则 chunk 会超限 */
    private static final int MIN_BODY = 100;

    /** 标题链的字符上限（CHUNK_SIZE - MIN_BODY） */
    private static final int MAX_CHAIN = CHUNK_SIZE - MIN_BODY;

    /** 只由列表/引用标记构成的行：没有实质内容 */
    private static final Pattern MARKER_ONLY_LINE =
            Pattern.compile("^\\s*(?:>\\s*)*(?:(?:[-*+]|\\d+[.)])(?:\\s+|$))*$");

    private static final Parser PARSER = Parser.builder()
            .extensions(List.of(TablesExtension.create()))
            .build();

    /** 一个块：所属标题链 + 原文 + 是否原子块（原子块不跨块切断） */
    private record Block(String titleChain, String text, boolean atomic) {
    }

    public List<String> chunk(String markdown) {
        List<String> chunks = new ArrayList<>();
        if (markdown == null || markdown.isBlank()) {
            return chunks;
        }
        StringBuilder group = new StringBuilder();
        String groupChain = null;
        for (Block block : blocks(markdown)) {
            if (block.atomic()) {
                flush(chunks, group, groupChain);
                emitAtomic(chunks, block);
                continue;
            }
            if (!block.titleChain().equals(groupChain)) {
                flush(chunks, group, groupChain);
                groupChain = block.titleChain();
            }
            for (String piece : splitByLines(block.text(), CHUNK_SIZE - groupChain.length())) {
                if (group.length() + piece.length() > CHUNK_SIZE - groupChain.length()) {
                    flush(chunks, group, groupChain);
                }
                group.append(piece);
            }
        }
        flush(chunks, group, groupChain);
        return chunks;
    }

    /** 按 AST 顺序拆成块：标题更新标题链，代码块/表格标记为原子块 */
    private List<Block> blocks(String markdown) {
        Document document = PARSER.parse(markdown);
        List<Block> blocks = new ArrayList<>();
        Map<Integer, String> titles = new TreeMap<>();
        for (Node node : document.getChildren()) {
            if (node instanceof Heading heading) {
                int level = heading.getLevel();
                // 新的同级/更高级标题出现时，清掉更深层级的旧标题，否则会串到下一节
                titles.keySet().removeIf(key -> key > level);
                titles.put(level, heading.getText().toString().trim());
                continue;
            }
            String chain = titleChain(titles);
            List<Node> atomics = new ArrayList<>();
            collectAtomic(node, atomics);
            if (atomics.isEmpty()) {
                addBlock(blocks, markdown, node.getStartOffset(), node.getEndOffset(), chain, false);
                continue;
            }
            // 容器（列表/引用）里的原子块：用游标把容器区间按原子块切开，
            // 原文每个字节只落一次，原子块自身不被拦腰截断
            int cursor = node.getStartOffset();
            for (Node atomic : atomics) {
                int start = atomicStart(markdown, atomic.getStartOffset());
                int end = atomic.getEndOffset();
                addBlock(blocks, markdown, cursor, start, chain, false);
                addBlock(blocks, markdown, start, end, chain, true);
                cursor = end;
            }
            addBlock(blocks, markdown, cursor, node.getEndOffset(), chain, false);
        }
        return blocks;
    }

    /** 递归收集节点下的原子块（代码块/表格），按文档顺序；原子块内部不再往下找 */
    private void collectAtomic(Node node, List<Node> out) {
        if (isAtomic(node)) {
            out.add(node);
            return;
        }
        for (Node child : node.getChildren()) {
            collectAtomic(child, out);
        }
    }

    /** 按 offset 区间切一块出来；空白区间直接丢弃 */
    private void addBlock(List<Block> blocks, String markdown, int start, int end, String chain, boolean atomic) {
        String text = slice(markdown, start, end);
        if (text.isBlank()) {
            return;
        }
        if (!atomic && !carriesContent(text)) {
            return;
        }
        blocks.add(new Block(chain, text, atomic));
    }

    /**
     * 原子块的起始偏移向前扩到行首：行首到原子之间只有空白时，这段缩进属于原子块本身
     * （列表缩进、引用标记的缩进、缩进代码块的 4 空格）。
     *
     * <p>不扩的话原子块首行会与内行不一致：缩进代码块的首行丢了 4 空格，
     * 列表里的围栏代码块首行没有列表缩进而内行有，切出来不再是合法 markdown。
     */
    private int atomicStart(String markdown, int start) {
        if (start <= 0 || start >= markdown.length()) {
            return start;
        }
        int lineStart = markdown.lastIndexOf('\n', start - 1) + 1;
        for (int i = lineStart; i < start; i++) {
            char c = markdown.charAt(i);
            if (c != ' ' && c != '\t') {
                return start;
            }
        }
        return lineStart;
    }

    /**
     * 文本区是否带实质内容：只剩列表/引用标记的行不算内容。
     *
     * <p>列表里只有代码块时，代码块前面的 "- " 会单独成为一片噪音切片。
     * 水平线 "---" 不是标记行，不会被误删。
     */
    private boolean carriesContent(String text) {
        for (String line : text.split("\n", -1)) {
            if (!MARKER_ONLY_LINE.matcher(line).matches()) {
                return true;
            }
        }
        return false;
    }

    /** 原子块独立成片；超长时按行切开，续片带「（续）」标记 */
    private void emitAtomic(List<String> chunks, Block block) {
        int budget = CHUNK_SIZE - block.titleChain().length() - CONTINUATION.length() - 1;
        List<String> pieces = splitByLines(block.text(), budget);
        for (int i = 0; i < pieces.size(); i++) {
            String prefix = i == 0 ? block.titleChain() : block.titleChain() + CONTINUATION + "\n";
            chunks.add(prefix + stripTrailingNewlines(pieces.get(i)));
        }
    }

    /**
     * 标题链：从外到内逐级展开，末尾留一个空行把标题与正文隔开。
     *
     * <p>链长必须收敛到 MAX_CHAIN 以内：链本身也是 chunk 的一部分，标题再长也不能把
     * chunk 顶破上限。先截最内层（层级最深）的标题文字，不够就逐层丢内层标题。
     */
    private String titleChain(Map<Integer, String> titles) {
        if (titles.isEmpty()) {
            return "";
        }
        Map<Integer, String> capped = new TreeMap<>(titles);
        String chain = renderChain(capped);
        while (chain.length() > MAX_CHAIN && !capped.isEmpty()) {
            int deepest = Collections.max(capped.keySet());
            String text = capped.get(deepest);
            int overflow = chain.length() - MAX_CHAIN;
            if (text.length() > overflow) {
                capped.put(deepest, text.substring(0, text.length() - overflow));
            } else {
                capped.remove(deepest);
            }
            chain = renderChain(capped);
        }
        return capped.isEmpty() ? "" : chain;
    }

    /** 渲染标题链：每级一行，末尾再补一个空行把标题与正文隔开 */
    private String renderChain(Map<Integer, String> titles) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Integer, String> entry : titles.entrySet()) {
            sb.append("#".repeat(entry.getKey())).append(' ').append(entry.getValue()).append('\n');
        }
        return sb.append('\n').toString();
    }

    /** 原子块：代码块与表格不跨块切断 */
    private boolean isAtomic(Node node) {
        return node instanceof FencedCodeBlock
                || node instanceof IndentedCodeBlock
                || node instanceof TableBlock;
    }

    /**
     * 按 offset 区间从原文截取（不走渲染器，避免丢失链接 URL / 代码缩进 / 表格结构），
     * 不动任何空白。
     *
     * <p>尾随换行不在这里剥：段落之间的空行靠它保留，最终的收尾交给
     * {@link #flush} 和 {@link #emitAtomic}。
     */
    private String slice(String markdown, int start, int end) {
        if (start < 0 || end <= start || end > markdown.length()) {
            return "";
        }
        return markdown.substring(start, end);
    }

    /** 只去掉尾随换行，不动其它空白（代码块的缩进要保留） */
    private String stripTrailingNewlines(String text) {
        int end = text.length();
        while (end > 0 && (text.charAt(end - 1) == '\n' || text.charAt(end - 1) == '\r')) {
            end--;
        }
        return text.substring(0, end);
    }

    /** 按行切成不超过 budget 的片段；单行本身就超长时按字符硬切 */
    private List<String> splitByLines(String text, int budget) {
        // 预算至少为 1：预算 ≤ 0 时硬切会切不动（end == start）导致死循环
        int limit = Math.max(budget, 1);
        List<String> pieces = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            String candidate = line + "\n";
            if (current.length() > 0 && current.length() + candidate.length() > limit) {
                pieces.add(current.toString());
                current.setLength(0);
            }
            if (candidate.length() > limit) {
                int start = 0;
                while (start < candidate.length()) {
                    int end = Math.min(start + limit, candidate.length());
                    pieces.add(candidate.substring(start, end));
                    start = end;
                }
                continue;
            }
            current.append(candidate);
        }
        if (current.length() > 0) {
            pieces.add(current.toString());
        }
        return pieces;
    }

    /** 把累积的正文刷成一个 chunk；标题链为空时不加前缀 */
    private void flush(List<String> chunks, StringBuilder group, String chain) {
        if (group.length() == 0) {
            return;
        }
        String body = stripTrailingNewlines(group.toString());
        if (!body.isBlank()) {
            chunks.add((chain == null ? "" : chain) + body);
        }
        group.setLength(0);
    }
}
