package com.minicoze.server.knowledge.parser;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 纯文本解析。
 *
 * 🔴 钉的是 BOM 与空行分段：BOM 不剥的话切片正文带着 U+FEFF 参与向量化，
 * 既污染 embedding 又在展示时露出一个不可见字符。
 */
@DisplayName("纯文本解析")
class TxtDocumentParserTest {

    private final TxtDocumentParser parser = new TxtDocumentParser();

    @Test
    @DisplayName("按空行分段")
    void splitsOnBlankLines() {
        ParsedDocument parsed = parser.parse(
                "第一段。\n\n第二段。\n\n第三段。".getBytes(StandardCharsets.UTF_8), "txt");

        assertThat(parsed.blocks()).hasSize(3);
        assertThat(parsed.blocks().get(0).text()).isEqualTo("第一段。");
        assertThat(parsed.blocks().get(2).text()).isEqualTo("第三段。");
        assertThat(parsed.pageCount()).isZero();
    }

    @Test
    @DisplayName("段内换行保留（不是把整段压成一行）")
    void keepsInnerLineBreaks() {
        ParsedDocument parsed = parser.parse(
                "第一行\n第二行".getBytes(StandardCharsets.UTF_8), "txt");

        assertThat(parsed.blocks()).hasSize(1);
        assertThat(parsed.blocks().get(0).text()).isEqualTo("第一行\n第二行");
    }

    @Test
    @DisplayName("UTF-8 BOM 被剥掉")
    void stripsBom() {
        byte[] withBom = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'h', 'i'};

        ParsedDocument parsed = parser.parse(withBom, "txt");

        assertThat(parsed.blocks()).hasSize(1);
        assertThat(parsed.blocks().get(0).text()).isEqualTo("hi");
        assertThat(parsed.toPlainText()).doesNotContain("\uFEFF");
    }

    @Test
    @DisplayName("空内容 → 空块序列")
    void emptyContentHasNoBlocks() {
        ParsedDocument parsed = parser.parse(new byte[0], "txt");

        assertThat(parsed.blocks()).isEmpty();
        assertThat(parsed.isEmpty()).isTrue();
    }

    @Test
    @DisplayName("纯空白的段落被丢掉，不产生空块")
    void blankSegmentsDropped() {
        ParsedDocument parsed = parser.parse(
                "  \n\n   \n".getBytes(StandardCharsets.UTF_8), "txt");

        assertThat(parsed.blocks()).isEmpty();
    }

    @Test
    @DisplayName("支持的类型只有 txt")
    void supportsOnlyTxt() {
        assertThat(parser.supports("txt")).isTrue();
        assertThat(parser.supports("md")).isFalse();
        assertThat(parser.supports("pdf")).isFalse();
    }
}
