package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;

/** 分页参数护栏：page >= 1，pageSize 1..100（与平台分页约定一致）。 */
final class Pages {

    private Pages() {
    }

    static int checkPage(Integer page) {
        int value = page == null ? 1 : page;
        if (value < 1) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "page 必须 >= 1");
        }
        return value;
    }

    static int checkPageSize(Integer pageSize) {
        int value = pageSize == null ? 20 : pageSize;
        if (value < 1 || value > 100) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "pageSize 必须为 1..100");
        }
        return value;
    }
}