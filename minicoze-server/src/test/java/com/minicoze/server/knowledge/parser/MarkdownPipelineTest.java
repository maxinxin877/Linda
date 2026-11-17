package com.minicoze.server.knowledge.parser;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.knowledge.chunk.ChunkConfig;
import com.minicoze.server.knowledge.chunk.ChunkResult;
import com.minicoze.server.knowledge.chunk.DocumentChunker;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Markdown 全链路：源码 → 块序列 → 切片。
 *
 * 这组用例是从一期 {@code MarkdownChunkerTest} 移植过来的**不变量**（不是输出快照）：
 * 一期是「按 markdown 源码行切」，二期改成「按块切」，切点位置会变，
 * 但「标题链带上下文、代码块不拦腰截断、表格整表保留、长度不超上限」这些
 * 真正要保住的性质不能变。
 */
@DisplayName("Markdown 解析 + 切片全链路")
class MarkdownPipelineTest {

    private final MarkdownDocumentParser parser = new MarkdownDocumentParser();
    private final DocumentChunker chunker = new DocumentChunker();

    private List<String> chunk(String markdown) {
        ParsedDocument parsed = parser.parse(markdown.getBytes(StandardCharsets.UTF_8), "md");
        return chunker.chunk(parsed, ChunkConfig.markdown()).stream()
                .map(ChunkResult::content)
                .toList();
    }

    @Test
    @DisplayName("二级标题下的正文带完整标题链")
    void titleChainPrefixed() {
        List<String> chunks = chunk("""
                # 安装指南

                ## Linux

                用 apt 安装。
                """);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0)).startsWith("# 安装指南\n## Linux\n\n");
        assertThat(chunks.get(0)).contains("用 apt 安装。");
    }

    @Test
    @DisplayName("不同标题下的内容分属不同 chunk")
    void headingIsHardBoundary() {
        List<String> chunks = chunk("""
                # 标题一

                正文一。

                # 标题二

                正文二。
                """);

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0)).contains("正文一。").doesNotContain("正文二。");
        assertThat(chunks.get(1)).startsWith("# 标题二").contains("正文二。");
    }

    @Test
    @DisplayName("上一节残留的子标题不会串到下一节")
    void staleChildHeadingDropped() {
        List<String> chunks = chunk("""
                # 一

                ## 二

                子内容。

                # 三

                新的顶层内容。
                """);

        assertThat(chunks.get(1)).startsWith("# 三").doesNotContain("## 二");
    }

    @Test
    @DisplayName("短代码块完整落在同一个 chunk 里")
    void shortCodeBlockNotSplit() {
        List<String> chunks = chunk("""
                # 代码

                ```java
                int a = 1;
                int b = 2;
                ```
                """);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0)).contains("```java\nint a = 1;\nint b = 2;\n```");
    }

    @Test
    @DisplayName("超长代码块按行切开，续块带「（续）」标记")
    void longCodeBlockSplitByLines() {
        String code = String.join("\n", java.util.stream.IntStream.range(0, 200)
                .mapToObj(i -> "int line" + i + " = " + i + ";")
                .toList());
        List<String> chunks = chunk("# 代码\n\n```java\n" + code + "\n```\n");

        assertThat(chunks.size()).isGreaterThan(1);
        assertThat(chunks.get(0)).doesNotContain("（续）");
        assertThat(chunks.get(1)).contains("（续）");
        assertThat(chunks).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(500));
    }

    @Test
    @DisplayName("表格整表保留，不被拆成两片")
    void tableKeptWhole() {
        List<String> chunks = chunk("""
                # 参数

                | 名称 | 说明 |
                |---|---|
                | timeout | 超时秒数 |
                | retries | 重试次数 |
                """);

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0)).contains("| timeout | 超时秒数 |");
        assertThat(chunks.get(0)).contains("| retries | 重试次数 |");
    }

    @Test
    @DisplayName("无标题的 md 也能切出非空 chunk")
    void noHeadingStillChunks() {
        List<String> chunks = chunk("第一段内容。\n\n第二段内容。\n");

        assertThat(chunks).isNotEmpty();
        assertThat(chunks.get(0)).contains("第一段内容。");
    }

    @Test
    @DisplayName("空输入 → 空列表，不抛异常")
    void emptyInput() {
        assertThat(chunk("")).isEmpty();
    }

    @Test
    @DisplayName("任何 chunk 都不超过 500 字符上限")
    void chunkLengthBounded() {
        StringBuilder md = new StringBuilder("# 标题\n\n");
        for (int i = 0; i < 80; i++) {
            md.append("这是第").append(i).append("段内容，长度适中，用来把章节撑到超过切片上限。\n\n");
        }

        List<String> chunks = chunk(md.toString());

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(500));
    }

    @Test
    @DisplayName("列表里的代码块不被从中间切断")
    void codeBlockInListNotSplit() {
        String code = String.join("\n", java.util.stream.IntStream.range(0, 60)
                .mapToObj(i -> "  x" + (i % 10) + ";")
                .toList());
        String wholeBlock = "```java\n" + code + "\n  ```";
        String md = "- " + "很长的说明文字".repeat(40) + "\n\n  ```java\n" + code + "\n  ```\n\n- 第二项\n";

        List<String> chunks = chunk(md);

        assertThat(chunks).anySatisfy(c -> assertThat(c).contains(wholeBlock));
        assertThat(chunks).filteredOn(c -> c.contains("```")).hasSize(1);
    }

    @Test
    @DisplayName("引用块里的代码块不被切断")
    void codeBlockInBlockQuoteNotSplit() {
        String code = String.join("\n", java.util.stream.IntStream.range(0, 60)
                .mapToObj(i -> "> x" + (i % 10) + ";")
                .toList());
        String wholeBlock = "```java\n" + code + "\n> ```";
        String md = "> " + "很长的说明文字".repeat(40) + "\n>\n> ```java\n" + code + "\n> ```\n";

        List<String> chunks = chunk(md);

        assertThat(chunks).anySatisfy(c -> assertThat(c).contains(wholeBlock));
        assertThat(chunks).filteredOn(c -> c.contains("```")).hasSize(1);
    }

    @Test
    @DisplayName("超长标题不会让 chunk 超过上限")
    void longHeadingDoesNotBreakLimit() {
        List<String> chunks = chunk("# " + "标".repeat(600) + "\n\n正文内容。\n");

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(500));
    }

    @Test
    @DisplayName("多层超长标题链也不会撑破 chunk 上限")
    void deepLongHeadingChainBounded() {
        List<String> chunks = chunk("# " + "一".repeat(300) + "\n\n## " + "二".repeat(300)
                + "\n\n### " + "三".repeat(300) + "\n\n正文。\n");

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(500));
    }

    @Test
    @DisplayName("两段之间保留空行")
    void blankLineBetweenParagraphsPreserved() {
        List<String> chunks = chunk("第一段。\n\n第二段。\n");

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0)).contains("第一段。\n\n第二段。");
    }

    @Test
    @DisplayName("缩进代码块保留四空格缩进")
    void indentedCodeBlockKeepsIndent() {
        List<String> chunks = chunk("# 代码\n\n    int a = 1;\n    int b = 2;\n");

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0)).contains("    int a = 1;\n    int b = 2;");
    }

    @Test
    @DisplayName("列表里代码块的首行与内行缩进一致")
    void codeBlockInListKeepsIndentOnFirstLine() {
        List<String> chunks = chunk("- 说明文字\n\n  ```java\n  int a = 1;\n  ```\n");

        assertThat(chunks).anySatisfy(c -> assertThat(c).contains("  ```java\n  int a = 1;\n  ```"));
    }

    @Test
    @DisplayName("列表里只有代码块时不产生只剩标记的碎块")
    void listWithOnlyCodeBlockHasNoMarkerOnlyChunk() {
        List<String> chunks = chunk("- ```java\n  int a = 1;\n  ```\n");

        assertThat(chunks).noneSatisfy(c -> assertThat(c.trim()).matches("[-*+]"));
        assertThat(chunks).anySatisfy(c -> assertThat(c).contains("int a = 1;"));
    }
}
