package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 切片器行为测试（500 绝对字符 / 50 重叠）。
 *
 * <p>纯单元测试：不依赖数据库与 Spring 容器。
 * 这里钉死的是「切片必须能覆盖全文且相邻切片有重叠」——
 * 一旦重叠被改成 0，语义割裂的召回问题在功能测试里几乎看不出来。
 */
@DisplayName("默认切片器：500/50 绝对字符")
class TextChunkerTest {

    private final TextChunker chunker = new TextChunker(new MarkdownChunker());

    @Test
    @DisplayName("短文本 → 单片，不丢字符")
    void shortText_singleChunk() {
        List<String> chunks = chunker.chunk("退货政策说明");

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0)).isEqualTo("退货政策说明");
    }

    @Test
    @DisplayName("长文本 → 多片且相邻片有 50 字符重叠")
    void longText_overlapPreserved() {
        String text = "a".repeat(1200);

        List<String> chunks = chunker.chunk(text);

        // 窗口 500、重叠 50 → 步长 450；1200 字需 ceil((1200-500)/450)+1 = 3 片
        assertThat(chunks).hasSize(3);
        assertThat(chunks.get(0)).hasSize(500);
        assertThat(chunks.get(1)).hasSize(500);
        assertThat(chunks.get(2)).hasSize(300);
        // 第二片起点 = 450，与第一片重叠 50
        assertThat(chunks.get(1).substring(0, 50)).isEqualTo(chunks.get(0).substring(450, 500));
    }

    @Test
    @DisplayName("纯空白片被丢弃，非空白片保留")
    void blankPiecesDropped() {
        List<String> chunks = chunker.chunk(" ".repeat(600) + "尾");

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0)).endsWith("尾");
    }

    @Test
    @DisplayName("空输入 → 空列表，不抛异常")
    void emptyInput_noChunks() {
        assertThat(chunker.chunk("")).isEmpty();
        assertThat(chunker.chunk(null)).isEmpty();
    }

    @Test
    @DisplayName("md 走结构感知切片：按标题分节，不按字符盲切")
    void markdownUsesStructureAwareChunking() {
        String md = """
                # 标题一

                正文一。

                # 标题二

                正文二。
                """;

        List<String> chunks = chunker.chunk(md, "md");

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0)).startsWith("# 标题一");
        assertThat(chunks.get(1)).startsWith("# 标题二");
    }

    @Test
    @DisplayName("非 md 文件仍走字符窗口，行为不变")
    void nonMarkdownKeepsWindowChunking() {
        String text = "a".repeat(1200);

        List<String> chunks = chunker.chunk(text, "txt");

        assertThat(chunks).hasSize(3);
        assertThat(chunks.get(0)).hasSize(500);
    }
}
