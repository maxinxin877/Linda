package com.minicoze.server.knowledge.parser;

import com.minicoze.server.common.document.TextDecoder;
import com.vladsch.flexmark.ast.BlockQuote;
import com.vladsch.flexmark.ast.FencedCodeBlock;
import com.vladsch.flexmark.ast.Heading;
import com.vladsch.flexmark.ast.IndentedCodeBlock;
import com.vladsch.flexmark.ast.ListBlock;
import com.vladsch.flexmark.ast.ListItem;
import com.vladsch.flexmark.ext.tables.TableBlock;
import com.vladsch.flexmark.ext.tables.TablesExtension;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.ast.Document;
import com.vladsch.flexmark.util.ast.Node;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Markdown 提取器：flexmark AST → 块序列。
 *
 * 正文从原始 md 源码按 AST 节点的 offset 截取，不走渲染器：渲染会丢掉链接 URL、
 * 代码块缩进和表格结构，切片正文再交给 embedding 就已经失真了。
 *
 * 列表按条目拆块（一个条目一块），否则几十条列表会粘成一大段，
 * 切片时必然从条目中间断开。
 */
@Component
public class MarkdownDocumentParser implements DocumentParser {

    private static final Parser PARSER = Parser.builder()
            .extensions(List.of(TablesExtension.create()))
            .build();

    @Override
    public boolean supports(String fileType) {
        return "md".equals(fileType);
    }

    @Override
    public ParsedDocument parse(byte[] bytes, String fileType) {
        String markdown = TextDecoder.decode(bytes);
        List<DocBlock> blocks = new ArrayList<>();
        Document document = PARSER.parse(markdown);
        for (Node node : document.getChildren()) {
            collect(node, markdown, blocks);
        }
        return new ParsedDocument("md", 0, blocks);
    }

    private void collect(Node node, String source, List<DocBlock> out) {
        if (node instanceof Heading heading) {
            String text = heading.getText().toString().trim();
            if (!text.isEmpty()) {
                out.add(DocBlock.heading(text, heading.getLevel(), null));
            }
            return;
        }
        if (node instanceof FencedCodeBlock || node instanceof IndentedCodeBlock) {
            // 代码块按 offset 截原文：缩进与围栏标记都是内容的一部分
            String text = slice(source, atomicStart(source, node.getStartOffset()), node.getEndOffset());
            if (!text.isBlank()) {
                out.add(DocBlock.code(stripTrailingNewlines(text), null));
            }
            return;
        }
        if (node instanceof TableBlock) {
            // 表格按 offset 截原文：保留原始管道表结构，不重建
            String text = slice(source, atomicStart(source, node.getStartOffset()), node.getEndOffset());
            if (!text.isBlank()) {
                out.add(DocBlock.table(stripTrailingNewlines(text), null));
            }
            return;
        }
        if (node instanceof ListBlock list) {
            collectList(list, source, out);
            return;
        }
        if (node instanceof BlockQuote quote) {
            // 递归进引用块：里面的代码块/表格也要当原子块。
            // 把整个引用当一段文字处理的话，引用里的代码块会被当正文拦腰截断。
            for (Node child : quote.getChildren()) {
                collect(child, source, out);
            }
            return;
        }
        if (node instanceof ListItem) {
            collectListItem(node, source, out);
            return;
        }
        String text = slice(source, node.getStartOffset(), node.getEndOffset());
        if (!text.isBlank()) {
            out.add(DocBlock.paragraph(stripTrailingNewlines(text), null));
        }
    }

    /** 列表：逐条目拆块，嵌套列表递归 */
    private void collectList(ListBlock list, String source, List<DocBlock> out) {
        for (Node item : list.getChildren()) {
            if (item instanceof ListItem) {
                collectListItem(item, source, out);
            }
        }
    }

    /** 列表条目：取条目的直接子块（嵌套列表另行递归），避免父子文本重复 */
    private void collectListItem(Node item, String source, List<DocBlock> out) {
        for (Node child : item.getChildren()) {
            if (child instanceof ListBlock nested) {
                collectList(nested, source, out);
                continue;
            }
            if (child instanceof FencedCodeBlock || child instanceof IndentedCodeBlock
                    || child instanceof TableBlock) {
                // 列表里的代码块/表格同样是原子块，且要保住列表缩进
                collect(child, source, out);
                continue;
            }
            String text = slice(source, child.getStartOffset(), child.getEndOffset());
            if (text.isBlank()) {
                continue;
            }
            out.add(DocBlock.paragraph(withListMarker(stripTrailingNewlines(text)), null));
        }
    }

    /** 条目文本缺列表标记时补一个：flexmark 的 offset 可能不含 "- " */
    private String withListMarker(String text) {
        String first = text.lines().findFirst().orElse("");
        String trimmed = first.stripLeading();
        boolean hasMarker = trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ")
                || trimmed.matches("^\\d+[.)]\\s.*");
        return hasMarker ? text : "- " + text;
    }

    /**
     * 原子块的起始偏移向前扩到行首：行首到原子之间只有空白时，这段缩进属于原子块本身
     * （列表缩进、引用标记的缩进、缩进代码块的 4 空格）。
     *
     * 不扩的话原子块首行会与内行不一致：缩进代码块的首行丢了 4 空格，
     * 列表里的围栏代码块首行没有列表缩进而内行有，切出来不再是合法 markdown。
     */
    private int atomicStart(String source, int start) {
        if (start <= 0 || start >= source.length()) {
            return start;
        }
        int lineStart = source.lastIndexOf('\n', start - 1) + 1;
        for (int i = lineStart; i < start; i++) {
            char c = source.charAt(i);
            if (c != ' ' && c != '\t') {
                return start;
            }
        }
        return lineStart;
    }

    /** 按 offset 区间从原文截取 */
    private String slice(String source, int start, int end) {
        if (start < 0 || end <= start || end > source.length()) {
            return "";
        }
        return source.substring(start, end);
    }

    /** 只去掉尾随换行，不动其它空白（代码块的缩进要保留） */
    private String stripTrailingNewlines(String text) {
        int end = text.length();
        while (end > 0 && (text.charAt(end - 1) == '\n' || text.charAt(end - 1) == '\r')) {
            end--;
        }
        return text.substring(0, end);
    }
}
