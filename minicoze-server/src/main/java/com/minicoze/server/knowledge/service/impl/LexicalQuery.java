package com.minicoze.server.knowledge.service.impl;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 词法检索的检索词拆分。
 *
 * 为什么不用 pg_trgm：实测（见设计文档 §4.1）pg_trgm 的 trigram 以「词」为单位生成，
 * 中文整段算一个词 → 短查询与长文档的 trigram 集合不相交 → similarity 恒 0，
 * 索引命中也是空结果。文档级词法检索必须自己做切词。
 *
 * 两路切词：
 * - 拉丁/数字：整体当一个词（错误码、SKU、英文术语），小写化；
 * - 中文：切重叠二元组（bigram）—— 「怎么申请退款」→ 怎么/么申/申请/请退/退款。
 *
 * LIKE 通配符必须转义：用户查「50%」时不转义会变成「%50%%」命中全库。
 */
@Component
public class LexicalQuery {

    /**
     * 拉丁/数字词：首字符是字母或数字，后续可含 . _ - %。
     *
     * {@code %} 与 {@code _} 一并纳入词内：它们是用户真的写出来的内容
     * （「50% 折扣」「a_b 字段」），拆开丢掉会让词义变形；
     * 它们同时是 LIKE 的通配符，所以拼 SQL 前必须转义（见 {@link #escapeAll}）。
     */
    private static final Pattern LATIN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.\\-%]{1,31}");
    /** 连续中文 */
    private static final Pattern CJK_RUN = Pattern.compile("[\\u4e00-\\u9fa5]+");

    /** 拉丁词上限 */
    private static final int MAX_LATIN = 8;
    /** 中文二元组上限 */
    private static final int MAX_CJK = 12;

    /**
     * 拆检索词（**原词，不转义**）。
     *
     * @param query 用户查询
     * @return 去重后的检索词；没有可用词时返回空列表
     */
    public List<String> terms(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        Set<String> result = new LinkedHashSet<>();
        Matcher latin = LATIN.matcher(query);
        int latinCount = 0;
        while (latin.find() && latinCount < MAX_LATIN) {
            String token = latin.group().toLowerCase(Locale.ROOT);
            if (token.length() >= 2) {
                result.add(token);
                latinCount++;
            }
        }
        Matcher cjk = CJK_RUN.matcher(query);
        int cjkCount = 0;
        while (cjk.find() && cjkCount < MAX_CJK) {
            String run = cjk.group();
            for (int i = 0; i + 1 < run.length(); i++) {
                if (cjkCount >= MAX_CJK) {
                    break;
                }
                result.add(run.substring(i, i + 2));
                cjkCount++;
            }
        }
        return new ArrayList<>(result);
    }

    /**
     * 转义 LIKE 通配符（**只在拼 SQL 时做**）。
     *
     * 用户查「50%」时不转义会变成「%50%%」命中全库。
     * 顺序不能反：先转义反斜杠。
     */
    public List<String> escapeAll(List<String> terms) {
        List<String> escaped = new ArrayList<>(terms.size());
        for (String term : terms) {
            escaped.add(term.replace("\\", "\\\\")
                    .replace("%", "\\%")
                    .replace("_", "\\_"));
        }
        return escaped;
    }
}
