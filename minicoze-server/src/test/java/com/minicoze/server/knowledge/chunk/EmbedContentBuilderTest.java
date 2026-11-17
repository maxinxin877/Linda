package com.minicoze.server.knowledge.chunk;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.knowledge.parser.ParseConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 向量输入文本的构造。
 *
 * 守的是「只影响向量输入」：content 保持原样，人读的那份不能因为向量改造而变形。
 */
@DisplayName("向量输入文本")
class EmbedContentBuilderTest {

    private final EmbedContentBuilder builder = new EmbedContentBuilder();

    @Test
    @DisplayName("全关时返回 null（回退 content，向量语义不变）")
    void returnsNullWhenDisabled() {
        String result = builder.build("普通正文", ParseConfig.defaults(), "手册.pdf");

        assertThat(result).isNull();
    }

    @Test
    @DisplayName("上下文增强：前置文档名")
    void prependsDocumentName() {
        ParseConfig config = new ParseConfig(false, false, false, false, true);

        String result = builder.build("正文内容", config, "退货手册");

        assertThat(result).contains("退货手册");
        assertThat(result).contains("正文内容");
    }

    @Test
    @DisplayName("上下文增强：切片已含同名标题时不重复注入（算出来没变化 → null）")
    void doesNotDuplicateSameTitle() {
        ParseConfig config = new ParseConfig(false, false, false, false, true);

        String result = builder.build("# 退货手册\n\n正文内容", config, "退货手册");

        // 与正文相同 → 返回 null（落库即 NULL，向量回退 content）
        assertThat(result).isNull();
    }

    @Test
    @DisplayName("表格双版本：表格切片转成行描述")
    void convertsTableChunk() {
        ParseConfig config = new ParseConfig(false, false, false, true, false);

        String result = builder.build("| 型号 | 价格 |\n|---|---|\n| A1 | 100 |",
                config, "报价.pdf");

        assertThat(result).contains("型号：A1");
    }

    @Test
    @DisplayName("default 档（字符窗）不做上下文增强：注入前缀会破坏窗口语义")
    void defaultStrategySkipsContextEnhancement() {
        ParseConfig config = new ParseConfig(false, false, false, false, true);

        String result = builder.build("正文内容", config, "退货手册", ChunkConfig.defaults());

        assertThat(result).isNull();
    }

    @Test
    @DisplayName("markdown / custom 档做上下文增强")
    void nonDefaultStrategyAppliesContextEnhancement() {
        ParseConfig config = new ParseConfig(false, false, false, false, true);

        assertThat(builder.build("正文内容", config, "退货手册", ChunkConfig.markdown()))
                .contains("退货手册");
        assertThat(builder.build("正文内容", config, "退货手册",
                ChunkConfig.resolve("custom", 800, 80, "sentence")))
                .contains("退货手册");
    }

    @Test
    @DisplayName("表格双版本在 default 档照常生效（内容改写不是长度注入）")
    void defaultStrategyStillConvertsTable() {
        ParseConfig config = new ParseConfig(false, false, false, true, false);

        String result = builder.build("| 型号 | 价格 |\n|---|---|\n| A1 | 100 |",
                config, "报价.pdf", ChunkConfig.defaults());

        assertThat(result).contains("型号：A1");
    }

    @Test
    @DisplayName("开关全关时返回 null：落库即 NULL，存量行为零变化")
    void returnsNullWhenBothOff() {
        ParseConfig config = new ParseConfig(false, false, false, false, false);

        assertThat(builder.build("| 型号 | 价格 |\n|---|---|\n| A1 | 100 |",
                config, "报价.pdf")).isNull();
    }
}
