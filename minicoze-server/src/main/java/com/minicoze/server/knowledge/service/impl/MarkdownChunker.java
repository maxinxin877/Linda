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
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Component;

/**
 * Markdown 结构感知切片。
 *
 * <p>正文从原始 md 源码按 AST 节点的 offset 截取，不走渲染器：渲染会丢掉链接 URL、
 * 代码块缩进和表格结构，切片正文再交给 embedding 就已经失真了。
 *
 * <p>切分规则：标题是硬边界（每个标题自带完整标题链作为上下文），代码块与表格是原子块
 * （不跨块切断，超长按行切开并标「（续）」），其余按段落累积到字符上限。
 */
@Component
public class MarkdownChunker {

    /** 单个 chunk 的字符上限（含标题链前缀），与 TextChunker.CHUNK_SIZE 对齐 */
    public static final int CHUNK_SIZE = TextChunker.CHUNK_SIZE;

    /** 超长块被切开后，续块的前缀标记 */
    private static final String CONTINUATION = "（续）";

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
            String text = source(markdown, node);
            if (text.isBlank()) {
                continue;
            }
            blocks.add(new Block(titleChain(titles), text, isAtomic(node)));
        }
        return blocks;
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

    /** 标题链：从外到内逐级展开，末尾留一个空行把标题与正文隔开 */
    private String titleChain(Map<Integer, String> titles) {
        if (titles.isEmpty()) {
            return "";
        }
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

    /** 按节点 offset 从原文截取（不走渲染器，避免丢失链接 URL / 代码缩进 / 表格结构） */
    private String source(String markdown, Node node) {
        int start = node.getStartOffset();
        int end = node.getEndOffset();
        if (start < 0 || end <= start || end > markdown.length()) {
            return "";
        }
        return stripTrailingNewlines(markdown.substring(start, end));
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
