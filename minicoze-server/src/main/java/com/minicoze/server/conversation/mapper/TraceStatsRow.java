package com.minicoze.server.conversation.mapper;

import java.time.LocalDateTime;

/**
 * 工作台统计的聚合行（MyBatis 直接映射）。
 *
 * 为什么是普通类而不是 record：MyBatis 把结果集映射到 record 需要
 * 构造器参数名与列名严格对应，而这里的列是 SQL 里起的别名；
 * 用 setter 映射更稳，也与本项目 Entity 手写 getter/setter 的风格一致。
 *
 * 所有字段都可能为 null：无数据时 COUNT 返回 0，但 AVG/PERCENTILE 返回 NULL。
 */
public class TraceStatsRow {

    private Long totalCount;
    private Long succeededCount;
    private Long failedCount;
    private Long abortedCount;
    private Long runningCount;
    private Long totalTokens;
    private Long avgTokens;
    private Long avgFirstTokenMs;
    private Long avgDurationMs;
    private Double p50DurationMs;
    private Double p95DurationMs;

    public Long getTotalCount() {
        return totalCount;
    }

    public void setTotalCount(Long totalCount) {
        this.totalCount = totalCount;
    }

    public Long getSucceededCount() {
        return succeededCount;
    }

    public void setSucceededCount(Long succeededCount) {
        this.succeededCount = succeededCount;
    }

    public Long getFailedCount() {
        return failedCount;
    }

    public void setFailedCount(Long failedCount) {
        this.failedCount = failedCount;
    }

    public Long getAbortedCount() {
        return abortedCount;
    }

    public void setAbortedCount(Long abortedCount) {
        this.abortedCount = abortedCount;
    }

    public Long getRunningCount() {
        return runningCount;
    }

    public void setRunningCount(Long runningCount) {
        this.runningCount = runningCount;
    }

    public Long getTotalTokens() {
        return totalTokens;
    }

    public void setTotalTokens(Long totalTokens) {
        this.totalTokens = totalTokens;
    }

    public Long getAvgTokens() {
        return avgTokens;
    }

    public void setAvgTokens(Long avgTokens) {
        this.avgTokens = avgTokens;
    }

    public Long getAvgFirstTokenMs() {
        return avgFirstTokenMs;
    }

    public void setAvgFirstTokenMs(Long avgFirstTokenMs) {
        this.avgFirstTokenMs = avgFirstTokenMs;
    }

    public Long getAvgDurationMs() {
        return avgDurationMs;
    }

    public void setAvgDurationMs(Long avgDurationMs) {
        this.avgDurationMs = avgDurationMs;
    }

    public Double getP50DurationMs() {
        return p50DurationMs;
    }

    public void setP50DurationMs(Double p50DurationMs) {
        this.p50DurationMs = p50DurationMs;
    }

    public Double getP95DurationMs() {
        return p95DurationMs;
    }

    public void setP95DurationMs(Double p95DurationMs) {
        this.p95DurationMs = p95DurationMs;
    }

    /** 供 Service 判断"窗口内是否一条都没有" */
    public long totalOrZero() {
        return totalCount == null ? 0L : totalCount;
    }
}