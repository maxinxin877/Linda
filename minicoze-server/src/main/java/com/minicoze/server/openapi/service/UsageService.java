package com.minicoze.server.openapi.service;

import com.minicoze.server.openapi.vo.UsageVO;

import java.time.LocalDate;

/**
 * 用量统计服务。
 */
public interface UsageService {

    /**
     * 查询某把 API Key 在时间范围内的用量（按天聚合）。
     *
     * @param apiKeyId 当前 API Key 的 ID（由鉴权上下文提供）
     * @param from     起始日期（含）
     * @param to       结束日期（含）
     */
    UsageVO usage(Long apiKeyId, LocalDate from, LocalDate to);
}
