package com.minicoze.server.knowledge.chunk;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.knowledge.parser.DocBlock;
import com.minicoze.server.knowledge.parser.ParsedDocument;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 结构感知切片的不变量。
 *
 * 🔴 这组测试钉的是「不切碎句子、表格、代码块」：盲切会把一个函数切成
 * 一半函数头一半函数体，把一个表格切成两半，向量化后既召不回也读不懂，
 * 而且功能测试里看不出来。
 *
 * 每个否定断言都配了一条「必须有 X」的对照用例：只断言「没被切开」的话，
 * 解析层把内容整段丢掉也能过。
 */
@DisplayName("结构感知切片")
class DocumentChunkerTest {

    private final DocumentChunker chunker = new DocumentChunker();

    private ParsedDocument doc(DocBlock... blocks) {
        return new ParsedDocument("txt", 0, List.of(blocks));
    }

    /** custom 档：可配大小与边界 */
    private ChunkConfig custom(int size, ChunkBoundary boundary) {
        return new ChunkConfig(ChunkConfig.STRATEGY_CUSTOM, size, 0, boundary);
    }

    @Test
    @DisplayName("标题链作为上下文前缀带在 chunk 开头")
    void titleChainPrefixed() {
        ParsedDocument document = doc(
                DocBlock.heading("安装指南", 1, null),
                DocBlock.heading("Linux", 2, null),
                DocBlock.paragraph("用 apt 安装。", null));

        List<ChunkResult> chunks = chunker.chunk(document, ChunkConfig.markdown());

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).content()).startsWith("# 安装指南\n## Linux\n\n");
        // 对照：正文真的在里面，不是只剩标题链
        assertThat(chunks.get(0).content()).contains("用 apt 安装。");
    }

    @Test
    @DisplayName("不同标题下的内容分属不同 chunk")
    void headingIsHardBoundary() {
        ParsedDocument document = doc(
                DocBlock.heading("标题一", 1, null),
                DocBlock.paragraph("正文一。", null),
                DocBlock.heading("标题二", 1, null),
                DocBlock.paragraph("正文二。", null));

        List<ChunkResult> chunks = chunker.chunk(document, ChunkConfig.markdown());

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).content()).contains("正文一。").doesNotContain("正文二。");
        assertThat(chunks.get(1).content()).startsWith("# 标题二").contains("正文二。");
    }

    @Test
    @DisplayName("上一节残留的子标题不会串到下一节")
    void staleChildHeadingDropped() {
        ParsedDocument document = doc(
                DocBlock.heading("一", 1, null),
                DocBlock.heading("二", 2, null),
                DocBlock.paragraph("子内容。", null),
                DocBlock.heading("三", 1, null),
                DocBlock.paragraph("新的顶层内容。", null));

        List<ChunkResult> chunks = chunker.chunk(document, ChunkConfig.markdown());

        assertThat(chunks.get(1).content()).startsWith("# 三").doesNotContain("## 二");
        assertThat(chunks.get(1).content()).contains("新的顶层内容。");
    }

    @Test
    @DisplayName("表格整表保留，不被拆成两片")
    void tableKeptWhole() {
        String table = """
                | 名称 | 说明 |
                |---|---|
                | timeout | 超时秒数 |
                | retries | 重试次数 |""";
        ParsedDocument document = doc(
                DocBlock.heading("参数", 1, null),
                DocBlock.table(table, null));

        List<ChunkResult> chunks = chunker.chunk(document, ChunkConfig.markdown());

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).content()).contains(table);
    }

    @Test
    @DisplayName("超长表格按行切开，续片带「（续）」标记")
    void longTableSplitByLines() {
        StringBuilder table = new StringBuilder("| 名称 | 说明 |\n|---|---|\n");
        for (int i = 0; i < 100; i++) {
            table.append("| key").append(i).append(" | 说明文字 ").append(i).append(" |\n");
        }
        String whole = table.toString();
        ParsedDocument document = doc(DocBlock.table(whole, null));

        List<ChunkResult> chunks = chunker.chunk(document, custom(300, ChunkBoundary.PARAGRAPH));

        assertThat(chunks.size()).isGreaterThan(1);
        assertThat(chunks.get(0).content()).doesNotContain("（续）");
        assertThat(chunks.get(1).content()).contains("（续）");
        // 对照：表格的行没有丢，只是被分到了多片里
        assertThat(chunks).anySatisfy(c -> assertThat(c.content()).contains("| key0 | 说明文字 0 |"));
        assertThat(chunks).anySatisfy(c -> assertThat(c.content()).contains("| key99 | 说明文字 99 |"));
    }

    @Test
    @DisplayName("短代码块完整落在同一个 chunk 里")
    void shortCodeBlockNotSplit() {
        String code = """
                ```java
                int a = 1;
                int b = 2;
                ```""";
        ParsedDocument document = doc(
                DocBlock.heading("代码", 1, null),
                DocBlock.code(code, null));

        List<ChunkResult> chunks = chunker.chunk(document, ChunkConfig.markdown());

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).content()).contains(code);
    }

    @Test
    @DisplayName("超长代码块按行切开，续块带「（续）」标记")
    void longCodeBlockSplitByLines() {
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            code.append("int line").append(i).append(" = ").append(i).append(";\n");
        }
        ParsedDocument document = doc(DocBlock.code(code.toString(), null));

        List<ChunkResult> chunks = chunker.chunk(document, ChunkConfig.markdown());

        assertThat(chunks.size()).isGreaterThan(1);
        assertThat(chunks.get(0).content()).doesNotContain("（续）");
        assertThat(chunks.get(1).content()).contains("（续）");
        assertThat(chunks).allSatisfy(c -> assertThat(c.content().length()).isLessThanOrEqualTo(500));
        // 对照：代码内容没丢
        assertThat(chunks.get(0).content()).contains("int line0 = 0;");
    }

    @Test
    @DisplayName("句子边界：长段落按句切，不从句子中间断开")
    void sentenceBoundaryKeepsSentencesWhole() {
        String text = "句子一。".repeat(40);
        ParsedDocument document = doc(DocBlock.paragraph(text, null));

        List<ChunkResult> chunks = chunker.chunk(document, custom(100, ChunkBoundary.SENTENCE));

        assertThat(chunks.size()).isGreaterThan(1);
        // 每一片都只由完整句子拼成：没有「半个句子」
        assertThat(chunks).allSatisfy(c -> assertThat(c.content()).matches("(句子一。)+"));
        assertThat(chunks).allSatisfy(c -> assertThat(c.content()).endsWith("。"));
    }

    @Test
    @DisplayName("中文长句放不进剩余空间时整段另起，不从句子中间硬切")
    void chineseSentenceNotSplitWhenRoomTooSmall() {
        // 每段 30 字、无空格；chunkSize=100 → 第三段放不进第二块，边界退化成硬切
        String paragraph = "这是一段没有任何空格的中文句子用来测试边界行为。";
        String text = paragraph.repeat(6);
        ParsedDocument document = doc(DocBlock.paragraph(text, null));

        List<ChunkResult> chunks = chunker.chunk(document, custom(100, ChunkBoundary.SENTENCE));

        assertThat(chunks).isNotEmpty();
        // 每一片都必须是若干个完整句子（不能出现半个句子）
        assertThat(chunks).allSatisfy(c -> assertThat(c.content())
                .matches("(这是一段没有任何空格的中文句子用来测试边界行为。)+"));
    }

    @Test
    @DisplayName("没有句末标点时退到词边界，不把单词劈成两半")
    void noPunctuationFallsBackToWordBoundary() {
        String text = "supercalifragilistic ".repeat(40);
        ParsedDocument document = doc(DocBlock.paragraph(text, null));

        List<ChunkResult> chunks = chunker.chunk(document, custom(100, ChunkBoundary.SENTENCE));

        assertThat(chunks.size()).isGreaterThan(1);
        assertThat(chunks).allSatisfy(c -> assertThat(c.content())
                .matches("(supercalifragilistic )*supercalifragilistic"));
    }

    @Test
    @DisplayName("段落之间保留空行")
    void blankLineBetweenParagraphsPreserved() {
        ParsedDocument document = doc(
                DocBlock.paragraph("第一段。", null),
                DocBlock.paragraph("第二段。", null));

        List<ChunkResult> chunks = chunker.chunk(document, ChunkConfig.markdown());

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).content()).contains("第一段。\n\n第二段。");
    }

    @Test
    @DisplayName("PDF 页码：chunk 的页码取所含块的最小/最大页")
    void pageRangeFromBlocks() {
        ParsedDocument document = doc(
                DocBlock.heading("标题", 1, 1),
                DocBlock.paragraph("第一页正文。", 1),
                DocBlock.paragraph("第二页正文。", 2));

        List<ChunkResult> chunks = chunker.chunk(document, ChunkConfig.markdown());

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).pageStart()).isEqualTo(1);
        assertThat(chunks.get(0).pageEnd()).isEqualTo(2);
    }

    @Test
    @DisplayName("default 档走字符窗：不带标题链、不带页码")
    void defaultStrategyIsPlainCharacterWindow() {
        ParsedDocument document = doc(
                DocBlock.heading("标题", 1, 1),
                DocBlock.paragraph("正文内容。", 1));

        List<ChunkResult> chunks = chunker.chunk(document, ChunkConfig.defaults());

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).content()).doesNotContain("# 标题");
        assertThat(chunks.get(0).content()).contains("正文内容。");
        assertThat(chunks.get(0).pageStart()).isNull();
        assertThat(chunks.get(0).pageEnd()).isNull();
    }

    @Test
    @DisplayName("default 档：纯空白片被丢弃，非空白片保留")
    void blankPiecesDropped() {
        ParsedDocument document = doc(DocBlock.paragraph(" ".repeat(600) + "尾", null));

        List<ChunkResult> chunks = chunker.chunk(document, ChunkConfig.defaults());

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).content()).endsWith("尾");
    }

    @Test
    @DisplayName("default 档保持 500/50 的历史参数")
    void defaultStrategyKeepsHistoricalWindow() {
        String text = "a".repeat(1200);
        ParsedDocument document = doc(DocBlock.paragraph(text, null));

        List<ChunkResult> chunks = chunker.chunk(document, ChunkConfig.defaults());

        // 500 窗口 + 50 重叠：[0,500) [450,950) [900,1200)
        assertThat(chunks).hasSize(3);
        assertThat(chunks.get(0).content()).hasSize(500);
        assertThat(chunks.get(1).content()).hasSize(500);
        assertThat(chunks.get(2).content()).hasSize(300);
        // 重叠：第二片的前 50 个字符与第一片相同
        assertThat(chunks.get(1).content().substring(0, 50))
                .isEqualTo(chunks.get(0).content().substring(450, 500));
    }

    @Test
    @DisplayName("空输入 → 空列表，不抛异常")
    void emptyInput() {
        assertThat(chunker.chunk(null, ChunkConfig.markdown())).isEmpty();
        assertThat(chunker.chunk(doc(), ChunkConfig.markdown())).isEmpty();
    }

    @Test
    @DisplayName("任何 chunk 都不超过配置上限")
    void chunkLengthBounded() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 80; i++) {
            text.append("这是第").append(i).append("段内容，长度适中，用来把章节撑到超过切片上限。");
        }
        ParsedDocument document = doc(
                DocBlock.heading("标题", 1, null),
                DocBlock.paragraph(text.toString(), null));

        List<ChunkResult> chunks = chunker.chunk(document, ChunkConfig.markdown());

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(c -> assertThat(c.content().length()).isLessThanOrEqualTo(500));
    }

    @Test
    @DisplayName("超长标题不会让 chunk 超过上限")
    void longHeadingDoesNotBreakLimit() {
        ParsedDocument document = doc(
                DocBlock.heading("标".repeat(600), 1, null),
                DocBlock.paragraph("正文内容。", null));

        List<ChunkResult> chunks = chunker.chunk(document, ChunkConfig.markdown());

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(c -> assertThat(c.content().length()).isLessThanOrEqualTo(500));
        assertThat(chunks.get(0).content()).contains("正文内容。");
    }

    @Test
    @DisplayName("多层超长标题链也不会撑破 chunk 上限")
    void deepLongHeadingChainBounded() {
        ParsedDocument document = doc(
                DocBlock.heading("一".repeat(300), 1, null),
                DocBlock.heading("二".repeat(300), 2, null),
                DocBlock.heading("三".repeat(300), 3, null),
                DocBlock.paragraph("正文。", null));

        List<ChunkResult> chunks = chunker.chunk(document, ChunkConfig.markdown());

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(c -> assertThat(c.content().length()).isLessThanOrEqualTo(500));
        assertThat(chunks.get(0).content()).contains("正文。");
    }
}
