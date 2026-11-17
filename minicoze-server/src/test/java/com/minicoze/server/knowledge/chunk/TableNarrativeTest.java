package com.minicoze.server.knowledge.chunk;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 表格双版本：向量输入用自然语言行描述。
 *
 * 守的是「人读的那份仍然是表格」：一旦把 content 也改成行描述，
 * 用户在切片管理页看到的就是一堆「型号：A1」，表格结构全丢了。
 */
@DisplayName("表格双版本")
class TableNarrativeTest {

    private final TableNarrative narrative = new TableNarrative();

    @Test
    @DisplayName("表格 → 每行一条「表头：值」描述")
    void convertsTable() {
        String table = "| 型号 | 价格 |\n|---|---|\n| A1 | 100 |\n| B2 | 200 |";

        String result = narrative.toNarrative(table);

        assertThat(result).contains("型号：A1");
        assertThat(result).contains("价格：100");
        assertThat(result).contains("型号：B2");
    }

    @Test
    @DisplayName("对照：非表格内容返回 null（回退 content）")
    void returnsNullForPlainText() {
        assertThat(narrative.toNarrative("这是一段普通正文，没有表格。")).isNull();
    }

    @Test
    @DisplayName("带标题链前缀时只替换表格段，前缀保留")
    void keepsPrefix() {
        String content = "# 第一章 报价\n\n| 型号 | 价格 |\n|---|---|\n| A1 | 100 |";

        String result = narrative.toNarrative(content);

        assertThat(result).startsWith("# 第一章 报价");
        assertThat(result).contains("型号：A1");
    }

    @Test
    @DisplayName("只有表头没有数据行时返回 null（没有可描述的行）")
    void returnsNullWhenNoDataRows() {
        assertThat(narrative.toNarrative("| 型号 | 价格 |\n|---|---|")).isNull();
    }

    @Test
    @DisplayName("表头之后不是分隔行 → 不是表格，返回 null")
    void returnsNullWhenNoSeparatorRow() {
        assertThat(narrative.toNarrative("| 型号 | 价格 |\n| A1 | 100 |")).isNull();
    }
}
