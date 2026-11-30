package com.minicoze.server.knowledge.parser;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 内容清洗的三条规则。
 *
 * 每条规则都配一条「关闭时一行都不能少」的对照用例：
 * 防错测试最容易假绿 —— 桩没让缺陷真能发生时，用例是绿的但功能是坏的。
 */
@DisplayName("内容清洗")
class DocumentCleanerTest {

    private final DocumentCleaner cleaner = new DocumentCleaner();

    private static DocBlock para(String text, Integer page) {
        return DocBlock.paragraph(text, page);
    }

    @Test
    @DisplayName("页码行：纯数字 / 第N页 / Page N / - N - 四种形态都被去掉")
    void removesPageNumberLines() {
        List<DocBlock> blocks = List.of(
                para("正文第一段", 1),
                para("12", 1),
                para("第 3 页", 2),
                para("Page 7", 3),
                para("- 5 -", 4),
                para("正文第二段", 5));

        List<DocBlock> cleaned = cleaner.clean(blocks,
                new ParseConfig(false, true, false, false, false));

        assertThat(cleaned).extracting(DocBlock::text)
                .containsExactly("正文第一段", "正文第二段");
    }

    @Test
    @DisplayName("对照：关闭页码清洗时一行都不能少")
    void keepsPageNumberLinesWhenDisabled() {
        List<DocBlock> blocks = List.of(para("正文", 1), para("12", 1));

        List<DocBlock> cleaned = cleaner.clean(blocks, ParseConfig.defaults());

        assertThat(cleaned).hasSize(2);
    }

    @Test
    @DisplayName("页眉页脚：跨页重复出现的首行被去掉，正文里的同名行保留")
    void removesRepeatedHeaderLine() {
        // 5 页，每页首行都是「MiniCoze 手册」
        List<DocBlock> blocks = List.of(
                para("MiniCoze 手册", 1), para("正文一", 1),
                para("MiniCoze 手册", 2), para("正文二", 2),
                para("MiniCoze 手册", 3), para("正文三", 3));

        ParseConfig config = new ParseConfig(true, false, false, false, false);

        List<DocBlock> cleaned = cleaner.clean(blocks, config);

        assertThat(cleaned).extracting(DocBlock::text)
                .containsExactly("正文一", "正文二", "正文三");
    }

    @Test
    @DisplayName("对照：非 PDF（无页码）时页眉页脚规则不生效，一行都不删")
    void headerFooterOnlyAppliesToPagedDocuments() {
        List<DocBlock> blocks = List.of(
                para("MiniCoze 手册", null), para("正文一", null),
                para("MiniCoze 手册", null), para("正文二", null));
        ParseConfig config = new ParseConfig(true, false, false, false, false);

        List<DocBlock> cleaned = cleaner.clean(blocks, config);

        assertThat(cleaned).hasSize(4);
    }

    @Test
    @DisplayName("页码行：新增 第N页共M页 / N/M / Page N of M / 页码：N 形态")
    void removesMorePageNumberForms() {
        List<DocBlock> blocks = List.of(
                para("第 3 页 共 10 页", 1),
                para("3/10", 2),
                para("Page 3 of 10", 3),
                para("页码：3", 4),
                para("正文内容", 5));

        List<DocBlock> cleaned = cleaner.clean(blocks,
                new ParseConfig(false, true, false, false, false));

        assertThat(cleaned).extracting(DocBlock::text).containsExactly("正文内容");
    }

    @Test
    @DisplayName("规范化：NBSP / 全角空格 / 零宽字符被清理，换行保留")
    void normalizeInvisibleCharacters() {
        List<DocBlock> blocks = List.of(
                para("中\u00A0文\u3000识\u200B别", 1),
                para("第一行\n第二行", 1));

        List<DocBlock> cleaned = cleaner.clean(blocks, ParseConfig.defaults());

        assertThat(cleaned.get(0).text()).isEqualTo("中 文 识别");
        assertThat(cleaned.get(1).text()).isEqualTo("第一行\n第二行");
    }

    @Test
    @DisplayName("规范化：CODE 块保留缩进（空白在代码里有语义）")
    void normalizeKeepsCodeIndent() {
        List<DocBlock> blocks = List.of(DocBlock.code("    int a = 1;\n\treturn a;", 1));

        List<DocBlock> cleaned = cleaner.clean(blocks, ParseConfig.defaults());

        assertThat(cleaned.get(0).text()).isEqualTo("    int a = 1;\n\treturn a;");
    }

    @Test
    @DisplayName("对照：关闭规范化时原文一字不改")
    void normalizeCanBeDisabled() {
        DocumentCleaner raw = new DocumentCleaner(false);
        List<DocBlock> blocks = List.of(para("中\u00A0文\u3000识\u200B别", 1));

        List<DocBlock> cleaned = raw.clean(blocks, ParseConfig.defaults());

        assertThat(cleaned.get(0).text()).isEqualTo("中\u00A0文\u3000识\u200B别");
    }

    @Test
    @DisplayName("重复块：短文本（<8 字）即使出现 3 次也不删")
    void shortDuplicatesAreKept() {
        List<DocBlock> blocks = List.of(
                para("注意事项", 1), para("注意事项", 2), para("注意事项", 3));

        List<DocBlock> cleaned = cleaner.clean(blocks,
                new ParseConfig(false, false, true, false, false));

        assertThat(cleaned).hasSize(3);
    }

    @Test
    @DisplayName("重复块：TABLE / CODE 原子块不参与去重")
    void atomicBlocksAreNotDeduped() {
        List<DocBlock> blocks = List.of(
                DocBlock.table("| a | b |", 1),
                DocBlock.table("| a | b |", 2),
                DocBlock.table("| a | b |", 3));

        List<DocBlock> cleaned = cleaner.clean(blocks,
                new ParseConfig(false, false, true, false, false));

        assertThat(cleaned).hasSize(3);
    }

    @Test
    @DisplayName("清洗统计：规范化/去页码/去重复分别计数")
    void reportsCleanStats() {
        List<DocBlock> blocks = List.of(
                para("中\u00A0文", 1),
                para("12", 1),
                para("这是一段会重复出现的长内容", 1),
                para("这是一段会重复出现的长内容", 2),
                para("这是一段会重复出现的长内容", 3));

        DocumentCleaner.CleanResult result = cleaner.cleanWithStats(blocks,
                new ParseConfig(false, true, true, false, false));

        assertThat(result.normalizedBlocks()).isEqualTo(1);
        assertThat(result.removedPageNumbers()).isEqualTo(1);
        assertThat(result.removedDuplicates()).isEqualTo(2);
        assertThat(result.blocks()).hasSize(2);
    }

    @Test
    @DisplayName("重复块：归一化后出现 3 次只留首次，出现 2 次不动")
    void removesDuplicateBlocksOnlyFromThirdOccurrence() {
        List<DocBlock> blocks = List.of(
                para("这是一段会重复出现的正文内容", 1), para("正文", 1),
                para("这是一段会重复出现的正文内容", 2), para("正文", 2),
                para("这是一段会重复出现的正文内容", 3));

        List<DocBlock> cleaned = cleaner.clean(blocks,
                new ParseConfig(false, false, true, false, false));

        assertThat(cleaned).extracting(DocBlock::text)
                .containsExactly("这是一段会重复出现的正文内容", "正文", "正文");
    }

    @Test
    @DisplayName("对照：关闭重复块清洗时三份重复都保留")
    void keepsDuplicatesWhenDisabled() {
        List<DocBlock> blocks = List.of(
                para("重复内容", 1), para("重复内容", 2), para("重复内容", 3));

        List<DocBlock> cleaned = cleaner.clean(blocks, ParseConfig.defaults());

        assertThat(cleaned).hasSize(3);
    }

    @Test
    @DisplayName("重复块：归一化忽略空白与大小写")
    void duplicateDetectionIgnoresWhitespaceAndCase() {
        List<DocBlock> blocks = List.of(
                para("Hello  World", 1),
                para("hello world", 2),
                para("HELLO WORLD", 3));

        List<DocBlock> cleaned = cleaner.clean(blocks,
                new ParseConfig(false, false, true, false, false));

        assertThat(cleaned).hasSize(1);
    }

    @Test
    @DisplayName("清洗不动块类型与页码：切片溯源不受影响")
    void keepsTypeAndPage() {
        List<DocBlock> blocks = List.of(
                DocBlock.heading("标题", 1, 2),
                DocBlock.table("| a | b |", 3),
                para("12", 3));

        List<DocBlock> cleaned = cleaner.clean(blocks,
                new ParseConfig(false, true, false, false, false));

        assertThat(cleaned).extracting(DocBlock::type)
                .containsExactly(BlockType.HEADING, BlockType.TABLE);
        assertThat(cleaned.get(0).page()).isEqualTo(2);
        assertThat(cleaned.get(1).page()).isEqualTo(3);
    }
}
