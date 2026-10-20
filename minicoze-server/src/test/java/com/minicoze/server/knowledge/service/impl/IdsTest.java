package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 路径/Body 里 ID 的字符串 → Long 转换。
 *
 * <p>契约：接口层 ID 一律字符串雪花，格式非法一律 40000（不是 404、不是 500）。
 * 这层如果放行非法值，会带着脏数据进 SQL（{@code kbId='abc'} 变成 0 号库）。
 */
@DisplayName("雪花 ID 解析：非法一律 40000")
class IdsTest {

    @Test
    @DisplayName("合法雪花字符串 → Long")
    void validSnowflake_parsed() {
        assertThat(Ids.parse("1900000000000000001", "kbId")).isEqualTo(1900000000000000001L);
    }

    @Test
    @DisplayName("非数字 → 40000")
    void nonNumeric_throwsParamInvalid() {
        assertThatThrownBy(() -> Ids.parse("abc", "kbId"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.PARAM_INVALID));
    }

    @Test
    @DisplayName("空/空白/null → 40000")
    void blank_throwsParamInvalid() {
        assertThatThrownBy(() -> Ids.parse(null, "kbId"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> Ids.parse("  ", "kbId"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("溢出/超长 → 40000（不抛 NumberFormatException）")
    void overflow_throwsParamInvalid() {
        assertThatThrownBy(() -> Ids.parse("99999999999999999999999", "kbId"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.PARAM_INVALID));
    }

    @Test
    @DisplayName("非正数 → 40000")
    void nonPositive_throwsParamInvalid() {
        assertThatThrownBy(() -> Ids.parse("0", "kbId"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> Ids.parse("-1", "kbId"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("parseOrNull：空值 → null，非法值仍 40000")
    void parseOrNull_blankIsNull() {
        assertThat(Ids.parseOrNull(null, "kbId")).isNull();
        assertThat(Ids.parseOrNull("", "kbId")).isNull();
        assertThatThrownBy(() -> Ids.parseOrNull("abc", "kbId"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("Long → 字符串回传，null 保持 null")
    void str_roundTrip() {
        assertThat(Ids.str(1900000000000000001L)).isEqualTo("1900000000000000001");
        assertThat(Ids.str(null)).isNull();
    }
}
