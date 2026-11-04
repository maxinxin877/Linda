package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Markdown 结构感知切片。
 *
 * <p>🔴 这类测试钉的是「代码块不能被从中间切断」：500 字符的盲切会把一个函数切成
 * 一半函数头一半函数体，向量化后既召不回也读不懂，而且功能测试里看不出来。
 */
@DisplayName("Markdown 结构感知切片")
class MarkdownChunkerTest {

    private final MarkdownChunker chunker = new MarkdownChunker();

    @Test
    @DisplayName("二级标题下的正文带完整标题链")
    void titleChainPrefixed() {
        String md = """
                # 安装指南

                ## Linux

                用 apt 安装。
                """;

        List<String> chunks = chunker.chunk(md);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0)).startsWith("# 安装指南\n## Linux\n\n");
        assertThat(chunks.get(0)).contains("用 apt 安装。");
    }

    @Test
    @DisplayName("不同标题下的内容分属不同 chunk")
    void headingIsHardBoundary() {
        String md = """
                # 标题一

                正文一。

                # 标题二

                正文二。
                """;

        List<String> chunks = chunker.chunk(md);

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0)).contains("正文一。").doesNotContain("正文二。");
        assertThat(chunks.get(1)).startsWith("# 标题二").contains("正文二。");
    }

    @Test
    @DisplayName("上一节残留的子标题不会串到下一节")
    void staleChildHeadingDropped() {
        String md = """
                # 一

                ## 二

                子内容。

                # 三

                新的顶层内容。
                """;

        List<String> chunks = chunker.chunk(md);

        assertThat(chunks.get(1)).startsWith("# 三").doesNotContain("## 二");
    }

    @Test
    @DisplayName("短代码块完整落在同一个 chunk 里")
    void shortCodeBlockNotSplit() {
        String md = """
                # 代码

                ```java
                int a = 1;
                int b = 2;
                ```
                """;

        List<String> chunks = chunker.chunk(md);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0)).contains("```java\nint a = 1;\nint b = 2;\n```");
    }

    @Test
    @DisplayName("超长代码块按行切开，续块带「（续）」标记")
    void longCodeBlockSplitByLines() {
        String code = String.join("\n", java.util.stream.IntStream.range(0, 200)
                .mapToObj(i -> "int line" + i + " = " + i + ";")
                .toList());
        String md = "# 代码\n\n```java\n" + code + "\n```\n";

        List<String> chunks = chunker.chunk(md);

        assertThat(chunks.size()).isGreaterThan(1);
        assertThat(chunks.get(0)).doesNotContain("（续）");
        assertThat(chunks.get(1)).contains("（续）");
        // 切开后的每一片都不超上限
        assertThat(chunks).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(500));
    }

    @Test
    @DisplayName("表格整表保留，不被拆成两片")
    void tableKeptWhole() {
        String md = """
                # 参数

                | 名称 | 说明 |
                |---|---|
                | timeout | 超时秒数 |
                | retries | 重试次数 |
                """;

        List<String> chunks = chunker.chunk(md);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0)).contains("| timeout | 超时秒数 |");
        assertThat(chunks.get(0)).contains("| retries | 重试次数 |");
    }

    @Test
    @DisplayName("无标题的 md 也能切出非空 chunk")
    void noHeadingStillChunks() {
        String md = "第一段内容。\n\n第二段内容。\n";

        List<String> chunks = chunker.chunk(md);

        assertThat(chunks).isNotEmpty();
        assertThat(chunks.get(0)).contains("第一段内容。");
    }

    @Test
    @DisplayName("空输入 → 空列表，不抛异常")
    void emptyInput() {
        assertThat(chunker.chunk("")).isEmpty();
        assertThat(chunker.chunk(null)).isEmpty();
    }

    @Test
    @DisplayName("任何 chunk 都不超过 500 字符上限")
    void chunkLengthBounded() {
        StringBuilder md = new StringBuilder("# 标题\n\n");
        for (int i = 0; i < 80; i++) {
            md.append("这是第").append(i).append("段内容，长度适中，用来把章节撑到超过切片上限。\n\n");
        }

        List<String> chunks = chunker.chunk(md.toString());

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(500));
    }

    @Test
    @DisplayName("列表里的代码块不被从中间切断")
    void codeBlockInListNotSplit() {
        // 代码块每行都缩进两格，才能被 flexmark 认成列表项里的围栏代码块
        String code = String.join("\n", IntStream.range(0, 60)
                .mapToObj(i -> "  x" + (i % 10) + ";")
                .toList());
        String wholeBlock = "```java\n" + code + "\n  ```";
        String md = "- " + "很长的说明文字".repeat(40) + "\n\n  ```java\n" + code + "\n  ```\n\n- 第二项\n";

        List<String> chunks = chunker.chunk(md);

        // 整块代码必须原样落在一个 chunk 里
        assertThat(chunks).anySatisfy(c -> assertThat(c).contains(wholeBlock));
        // 且不能出现「只有半个围栏」的碎片
        assertThat(chunks).filteredOn(c -> c.contains("```")).hasSize(1);
    }

    @Test
    @DisplayName("引用块里的代码块不被切断")
    void codeBlockInBlockQuoteNotSplit() {
        // flexmark 会把 "> ```java" 解析成 BlockQuote 里的 FencedCodeBlock，
        // 代码正文每行仍带 "> " 前缀，围栏本身完整
        String code = String.join("\n", IntStream.range(0, 60)
                .mapToObj(i -> "> x" + (i % 10) + ";")
                .toList());
        String wholeBlock = "```java\n" + code + "\n> ```";
        String md = "> " + "很长的说明文字".repeat(40) + "\n>\n> ```java\n" + code + "\n> ```\n";

        List<String> chunks = chunker.chunk(md);

        assertThat(chunks).anySatisfy(c -> assertThat(c).contains(wholeBlock));
        assertThat(chunks).filteredOn(c -> c.contains("```")).hasSize(1);
    }

    @Test
    @DisplayName("超长标题不会让 chunk 超过上限")
    void longHeadingDoesNotBreakLimit() {
        String title = "标".repeat(600);
        String md = "# " + title + "\n\n正文内容。\n";

        List<String> chunks = chunker.chunk(md);

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(500));
    }

    @Test
    @DisplayName("多层超长标题链也不会撑破 chunk 上限")
    void deepLongHeadingChainBounded() {
        String md = "# " + "一".repeat(300) + "\n\n## " + "二".repeat(300) + "\n\n### " + "三".repeat(300)
                + "\n\n正文。\n";

        List<String> chunks = chunker.chunk(md);

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(500));
    }

    @Test
    @DisplayName("两段之间保留空行")
    void blankLineBetweenParagraphsPreserved() {
        String md = "第一段。\n\n第二段。\n";

        List<String> chunks = chunker.chunk(md);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0)).contains("第一段。\n\n第二段。");
    }

    @Test
    @DisplayName("缩进代码块保留四空格缩进")
    void indentedCodeBlockKeepsIndent() {
        String md = "# 代码\n\n    int a = 1;\n    int b = 2;\n";

        List<String> chunks = chunker.chunk(md);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0)).contains("    int a = 1;\n    int b = 2;");
    }

    @Test
    @DisplayName("列表里代码块的首行与内行缩进一致")
    void codeBlockInListKeepsIndentOnFirstLine() {
        String md = "- 说明文字\n\n  ```java\n  int a = 1;\n  ```\n";

        List<String> chunks = chunker.chunk(md);

        assertThat(chunks).anySatisfy(c -> assertThat(c).contains("  ```java\n  int a = 1;\n  ```"));
    }

    @Test
    @DisplayName("列表里只有代码块时不产生只剩标记的碎块")
    void listWithOnlyCodeBlockHasNoMarkerOnlyChunk() {
        String md = "- ```java\n  int a = 1;\n  ```\n";

        List<String> chunks = chunker.chunk(md);

        assertThat(chunks).noneSatisfy(c -> assertThat(c.trim()).matches("[-*+]"));
    }
}
