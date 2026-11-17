package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 词法检索词拆分。
 *
 * 守的是「拆出来的词能真的命中正文」：中文切二元组、拉丁整体保留，
 * 两个方向都不能错 —— 切太碎会全库命中，切太粗会一个都命不中。
 */
@DisplayName("词法检索词")
class LexicalQueryTest {

    private final LexicalQuery lexicalQuery = new LexicalQuery();

    @Test
    @DisplayName("中文串切重叠二元组")
    void splitsCjkIntoBigrams() {
        List<String> terms = lexicalQuery.terms("怎么申请退款");

        assertThat(terms).contains("怎么", "么申", "申请", "请退", "退款");
    }

    @Test
    @DisplayName("拉丁词整体保留并转小写")
    void keepsLatinTokens() {
        List<String> terms = lexicalQuery.terms("报 44017 错误码 refundPolicy");

        assertThat(terms).contains("44017", "refundpolicy");
    }

    @Test
    @DisplayName("单字中文没有二元组，不产出检索词")
    void singleCjkCharHasNoTerms() {
        assertThat(lexicalQuery.terms("钱")).isEmpty();
    }

    @Test
    @DisplayName("通配符必须转义：50% 不能变成通配符")
    void escapesWildcards() {
        List<String> terms = lexicalQuery.terms("50% off");

        List<String> escaped = lexicalQuery.escapeAll(terms);

        assertThat(escaped).contains("50\\%");
        assertThat(escaped).noneMatch(t -> t.contains("%") && !t.contains("\\%"));
    }

    @Test
    @DisplayName("拆出来的词是原词（未转义），转义只在拼 SQL 时做")
    void termsAreRaw() {
        List<String> terms = lexicalQuery.terms("50% off");

        assertThat(terms).contains("50%");
    }

    @Test
    @DisplayName("下划线也要转义：LIKE 里 _ 是单字符通配符")
    void escapesUnderscore() {
        List<String> escaped = lexicalQuery.escapeAll(List.of("a_b"));

        assertThat(escaped).contains("a\\_b");
    }

    @Test
    @DisplayName("检索词有上限：超长查询不会把 SQL 撑爆")
    void capsTermCount() {
        List<String> terms = lexicalQuery.terms("一二三四五六七八九十一二三四五六七八九十"
                + "十一二三四五六七八九十十一二三四五六七八九十十一二三四五六七八九十");

        assertThat(terms).hasSizeLessThanOrEqualTo(20);
    }

    @Test
    @DisplayName("空查询不产出检索词")
    void blankQueryHasNoTerms() {
        assertThat(lexicalQuery.terms("  ")).isEmpty();
        assertThat(lexicalQuery.terms(null)).isEmpty();
    }
}
