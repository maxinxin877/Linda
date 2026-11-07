package com.minicoze.server.conversation.vo;

import java.util.List;

/**
 * 工作台运行统计（时间窗口内）。
 *
 * 为什么要有这个接口：链路列表不返回 total，前端只能对"最近 50 条"做聚合，
 * 那个口径会随翻页漂移——用户看到的"成功率"自己会变。这里按
 * {@code started_at >= since} 真正切窗口，数字才站得住。
 *
 * 字段口径统一说明：
 * - 全部只统计**顶层链路**（parent_trace_id 为空），不含工具/工作流内部子链路；
 * - {@code successRate} 的分母是**已结束**的链路（排除 RUNNING）：
 *   把进行中的算进分母会让成功率随刷新跳动；
 * - 耗时字段为整数毫秒，无数据时为 null（不是 0——0 会被读成"很快"）。
 *
 * @param days             统计窗口天数（前端用它生成"近 N 天"文案）
 * @param totalCount       窗口内顶层链路总数
 * @param succeededCount   成功数
 * @param failedCount      失败数（FAILED 与 TIMEOUT 合并：对使用者都是"没拿到结果"）
 * @param abortedCount     已中断数（主动取消，不算失败）
 * @param runningCount     进行中数
 * @param successRate      成功率百分比（0-100 的整数）；无已结束链路时为 null
 * @param totalTokens      窗口内 token 总量
 * @param avgTokens        单次平均 token
 * @param avgFirstTokenMs  平均首 token 耗时
 * @param avgDurationMs    平均总耗时
 * @param p50DurationMs    总耗时中位数
 * @param p95DurationMs    总耗时 P95
 * @param daily            按天趋势（缺失日期已补零）
 */
public record WorkbenchStatsVO(
        int days,
        long totalCount,
        long succeededCount,
        long failedCount,
        long abortedCount,
        long runningCount,
        Integer successRate,
        long totalTokens,
        Long avgTokens,
        Long avgFirstTokenMs,
        Long avgDurationMs,
        Long p50DurationMs,
        Long p95DurationMs,
        List<DailyPoint> daily) {

    /**
     * 日趋势的一个点。
     *
     * @param day   日期，格式 yyyy-MM-dd（不带时间与时区，避免前端解析歧义）
     * @param count 当天顶层链路数
     * @param failed 当天失败数
     */
    public record DailyPoint(String day, long count, long failed) {
    }
}