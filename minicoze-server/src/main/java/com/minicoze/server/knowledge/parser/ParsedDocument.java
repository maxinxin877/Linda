package com.minicoze.server.knowledge.parser;

import java.util.List;

/**
 * 解析结果：块序列 + 文档元信息。
 *
 * @param fileType   文件类型（小写，不含点）
 * @param pageCount  页数（PDF 才有，其它格式为 0）
 * @param blocks     块序列
 * @param strategy   实际使用的解析策略（PDF 才有：FAST/STANDARD/OCR/PRECISE；其它格式为 null）
 * @param parseMs    解析耗时（毫秒）
 * @param warnings   非致命提示（质量门/降级原因），落 knowledge_document.parse_warnings
 */
public record ParsedDocument(String fileType,
                             int pageCount,
                             List<DocBlock> blocks,
                             String strategy,
                             int parseMs,
                             List<String> warnings) {

    public ParsedDocument {
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    /** 非 PDF 解析器的兼容构造：没有策略与警告 */
    public ParsedDocument(String fileType, int pageCount, List<DocBlock> blocks) {
        this(fileType, pageCount, blocks, null, 0, List.of());
    }

    /**
     * 纯文本投影：块按顺序用空行拼起来。
     *
     * {@code default} 档（字符窗）跑在它上面 —— 与历史实现的差别只在
     * 「块之间多了一个空行、表格被渲染成 markdown 行」，切分参数与边界语义不变。
     */
    public String toPlainText() {
        StringBuilder sb = new StringBuilder();
        for (DocBlock block : blocks) {
            if (sb.length() > 0) {
                sb.append("\n\n");
            }
            sb.append(block.text());
        }
        return sb.toString();
    }

    /** 解析后是否没有任何可索引内容 */
    public boolean isEmpty() {
        return blocks.stream().allMatch(b -> b.text().isBlank());
    }

    /**
     * 换掉块序列（清洗后重建），其余字段保持。
     *
     * 清洗只改块序列，页数不变 —— 页数是文档的物理事实，清洗删块不改变页数。
     * 策略/耗时/警告同样保留：它们描述的是「这份文档是怎么被解析出来的」，
     * 清洗不改变这个事实，否则落库的可观测信息会丢。
     */
    public ParsedDocument withBlocks(List<DocBlock> blocks) {
        return new ParsedDocument(fileType, pageCount, blocks, strategy, parseMs, warnings);
    }
}
