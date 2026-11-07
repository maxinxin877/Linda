package com.minicoze.server.conversation.mapper;

import java.time.LocalDateTime;

/**
 * 日趋势聚合行（{@code date_trunc('day', started_at)} 的结果）。
 *
 * 无数据的日期不会出现在结果集中，补零由 Service 负责：
 * 在 SQL 里生成日期序列需要 union 一张日历表，对一个工作台小图不值得。
 */
public class TraceDailyRow {

    private LocalDateTime day;
    private Long totalCount;
    private Long failedCount;

    public LocalDateTime getDay() {
        return day;
    }

    public void setDay(LocalDateTime day) {
        this.day = day;
    }

    public Long getTotalCount() {
        return totalCount;
    }

    public void setTotalCount(Long totalCount) {
        this.totalCount = totalCount;
    }

    public Long getFailedCount() {
        return failedCount;
    }

    public void setFailedCount(Long failedCount) {
        this.failedCount = failedCount;
    }
}