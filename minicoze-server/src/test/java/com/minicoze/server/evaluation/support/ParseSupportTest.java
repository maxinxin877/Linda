package com.minicoze.server.evaluation.support;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 解析工具的单测。
 *
 * <p>这两件事都出过错，值得锁：
 * <ul>
 *   <li>ID 解析失败若走 NumberFormatException，会被全局兜底成 50000，
 *       前端以为后端崩了，实际只是传错参数</li>
 *   <li>分数解析要对付用户自己写的提示词，模型可能返回 JSON、也可能只给一句话</li>
 * </ul>
 */
class ParseSupportTest {

    @Test
    @DisplayName("合法数字 ID 正常转换")
    void parseId_valid() {
        assertEquals(2124874422715691010L, ParseSupport.parseId("2124874422715691010", "datasetId"));
    }

    @Test
    @DisplayName("非数字 ID 报 40000 而不是 50000")
    void parseId_nonNumeric() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> ParseSupport.parseId("abc", "datasetId"));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("必须是数字"));
    }

    @Test
    @DisplayName("空 ID 报 40000")
    void parseId_blank() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> ParseSupport.parseId("  ", "datasetId"));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("优先解析 JSON 里的 score 字段")
    void parseScore_jsonShape() {
        assertEquals(new BigDecimal("85"),
                ParseSupport.parseScore("{\"score\": 85, \"reason\": \"覆盖要点\"}"));
    }

    @Test
    @DisplayName("没有 JSON 时退化为取第一个数字")
    void parseScore_plainText() {
        // 这是真实会遇到的形态：提示词让模型「先给分再解释」，模型就回了这句话
        assertEquals(new BigDecimal("72"),
                ParseSupport.parseScore("我给 72 分，理由是覆盖了主要要点"));
    }

    @Test
    @DisplayName("小数分也能解析")
    void parseScore_decimal() {
        assertEquals(new BigDecimal("0.85"), ParseSupport.parseScore("得分 0.85"));
    }

    @Test
    @DisplayName("完全没有数字时抛异常，由调用方记成 failed")
    void parseScore_noNumber() {
        assertThrows(IllegalArgumentException.class,
                () -> ParseSupport.parseScore("无法判断"));
    }

    @Test
    @DisplayName("理由优先取 reason 字段")
    void parseReason_jsonShape() {
        assertEquals("覆盖了退货期限",
                ParseSupport.parseReason("{\"score\": 90, \"reason\": \"覆盖了退货期限\"}"));
    }

    @Test
    @DisplayName("没有 reason 字段时整段返回，便于排查模型说了什么")
    void parseReason_fallback() {
        assertEquals("模型胡言乱语", ParseSupport.parseReason("模型胡言乱语"));
    }

    @Test
    @DisplayName("超长文本按列宽截断，避免写库报 value too long")
    void truncate_overLength() {
        String longText = "a".repeat(1200);
        assertEquals(1000, ParseSupport.truncate(longText, 1000).length());
    }

    @Test
    @DisplayName("null 原样返回，不抛 NPE")
    void truncate_null() {
        assertNull(ParseSupport.truncate(null, 10));
    }
}
