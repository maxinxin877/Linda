package com.minicoze.server.conversation.service.impl;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.minicoze.server.conversation.mapper.AgentTraceMapper;
import com.minicoze.server.conversation.mapper.TraceDailyRow;
import com.minicoze.server.conversation.mapper.TraceStatsRow;
import com.minicoze.server.conversation.service.TraceStatsService;
import com.minicoze.server.conversation.vo.WorkbenchStatsVO;

/**
 * {@link TraceStatsService} 实现。
 *
 * 一律用 {@code started_at >= since} 切窗口，而不是"取最近 N 条再算"：
 * 后者会让成功率随页面刷新自己变化（样本在动），用户会误判系统不稳定。
 */
@Service
public class TraceStatsServiceImpl implements TraceStatsService {

    /** 窗口下限与上限：太小的窗口没统计意义，太大的窗口会扫全表 */
    private static final int MIN_DAYS = 1;
    private static final int MAX_DAYS = 90;

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final AgentTraceMapper agentTraceMapper;

    public TraceStatsServiceImpl(AgentTraceMapper agentTraceMapper) {
        this.agentTraceMapper = agentTraceMapper;
    }

    @Override
    public WorkbenchStatsVO stats(Long userId, int days) {
        int window = Math.min(Math.max(days, MIN_DAYS), MAX_DAYS);

        // 窗口起点取"今天往前 window-1 天的 00:00"，而不是 now - window*24h：
        // 后者会让"近 7 天"在一天中间滚动，昨天的数据可能只算进来一半，
        // 与界面上"近 7 天"的直觉不符。
        LocalDate today = LocalDate.now();
        LocalDate firstDay = today.minusDays(window - 1L);
        LocalDateTime since = firstDay.atStartOfDay();

        TraceStatsRow row = agentTraceMapper.selectStats(userId, since);
        long total = row == null ? 0L : row.totalOrZero();
        long succeeded = longOf(row == null ? null : row.getSucceededCount());
        long failed = longOf(row == null ? null : row.getFailedCount());
        long aborted = longOf(row == null ? null : row.getAbortedCount());
        long running = longOf(row == null ? null : row.getRunningCount());

        // 分母排除 RUNNING：进行中的既不算成功也不算失败，
        // 算进分母会让"成功率"随刷新跳动。
        long settled = succeeded + failed + aborted;
        Integer successRate = settled > 0
                ? (int) Math.round(succeeded * 100.0 / settled)
                : null;

        return new WorkbenchStatsVO(
                window,
                total,
                succeeded,
                failed,
                aborted,
                running,
                successRate,
                longOf(row == null ? null : row.getTotalTokens()),
                row == null ? null : row.getAvgTokens(),
                row == null ? null : row.getAvgFirstTokenMs(),
                row == null ? null : row.getAvgDurationMs(),
                roundOf(row == null ? null : row.getP50DurationMs()),
                roundOf(row == null ? null : row.getP95DurationMs()),
                buildDaily(userId, since, firstDay, window));
    }

    /**
     * 把 SQL 的分组结果补齐成连续的 N 天。
     *
     * 没有数据的那天必须补 0 而不是跳过：跳过会让折线图把
     * 11-05 和 11-07 连成一段，视觉上等于凭空多出一天的量。
     */
    private List<WorkbenchStatsVO.DailyPoint> buildDaily(Long userId, LocalDateTime since,
                                                         LocalDate firstDay, int window) {
        List<TraceDailyRow> rows = agentTraceMapper.selectDailyStats(userId, since);

        Map<String, long[]> byDay = new LinkedHashMap<>();
        for (TraceDailyRow r : rows) {
            if (r.getDay() == null) {
                continue;
            }
            byDay.put(r.getDay().format(DAY),
                    new long[] {longOf(r.getTotalCount()), longOf(r.getFailedCount())});
        }

        List<WorkbenchStatsVO.DailyPoint> points = new ArrayList<>(window);
        for (int i = 0; i < window; i++) {
            String key = firstDay.plusDays(i).format(DAY);
            long[] pair = byDay.get(key);
            points.add(new WorkbenchStatsVO.DailyPoint(
                    key,
                    pair == null ? 0L : pair[0],
                    pair == null ? 0L : pair[1]));
        }
        return points;
    }

    private static long longOf(Long value) {
        return value == null ? 0L : value;
    }

    /** PG 的 PERCENTILE_CONT 返回 numeric（映射成 Double），对外统一取整毫秒 */
    private static Long roundOf(Double value) {
        return value == null ? null : Math.round(value);
    }
}