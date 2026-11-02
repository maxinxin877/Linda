package com.minicoze.server.knowledge.support;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;

/**
 * id 的形态转换：HTTP 边界用字符串雪花，进 Service 前转 Long；组装响应对象时转回字符串。
 *
 * <p>放在 {@code knowledge.support} 而非 {@code knowledge.service.impl}，是因为 Controller 也要用
 * {@link #parse(String, String)} 在 HTTP 边界做校验 —— 跨包引 {@code impl} 包违反包结构约束
 * （{@code docs/08-后端包结构与命名规范.md} §2.2）。
 */
public final class Ids {

    private Ids() {
    }

    /** 字符串雪花 ID → Long；null / 空白 / 非数字 / 溢出 / 非正数 → 40000 */
    public static Long parse(String raw, String field) {
        if (raw == null || raw.isBlank() || raw.length() > 19) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, field + " 必须是字符串雪花 ID");
        }
        try {
            long value = Long.parseLong(raw.trim());
            if (value <= 0) {
                throw new NumberFormatException("non-positive");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, field + " 必须是字符串雪花 ID");
        }
    }

    /** 同 {@link #parse}，但 null / 空白返回 null */
    public static Long parseOrNull(String raw, String field) {
        return raw == null || raw.isBlank() ? null : parse(raw, field);
    }

    /** Long → 字符串雪花 ID（响应体里一律用字符串，避免前端 Number 丢精度） */
    public static String str(Long value) {
        return value == null ? null : String.valueOf(value);
    }
}
