package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;

/** 接口层 ID 全是字符串雪花，进 Service 后统一转 Long；格式非法 → 40000。 */
final class Ids {

    private Ids() {
    }

    static Long parse(String raw, String field) {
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

    static Long parseOrNull(String raw, String field) {
        return raw == null || raw.isBlank() ? null : parse(raw, field);
    }

    static String str(Long value) {
        return value == null ? null : String.valueOf(value);
    }
}