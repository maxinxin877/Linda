package com.minicoze.server.conversation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.minicoze.server.conversation.mapper.AgentTraceMapper;
import com.minicoze.server.conversation.mapper.TraceDailyRow;
import com.minicoze.server.conversation.mapper.TraceStatsRow;
import com.minicoze.server.conversation.service.impl.TraceStatsServiceImpl;
import com.minicoze.server.conversation.vo.WorkbenchStatsVO;

/**
 * 工作台统计的口径测试。
 *
 * 重点不是"数字对不对"，而是几处口径一旦写错就会误导用户的地方：
 * 1. 成功率分母必须排除 RUNNING，否则连续刷新时百分比自己跳；
 * 2. 无已结束链路时成功率必须是 null 而不是 0（0% 会被读成"全挂了"）；
 * 3. 日趋势必须补齐空格日期，否则折线图会把两天连成一段；
 * 4. days 必须夹紧到 1..90，防前端传 0 或 100000。
 */
@ExtendWith(MockitoExtension.class)
class TraceStatsServiceTest {

    @Mock
    private AgentTraceMapper agentTraceMapper;

    @InjectMocks
    private TraceStatsServiceImpl service;

    private TraceStatsRow row(long total, long succeeded, long failed, long aborted, long running) {
        TraceStatsRow r = new TraceStatsRow();
        r.setTotalCount(total);
        r.setSucceededCount(succeeded);
        r.setFailedCount(failed);
        r.setAbortedCount(aborted);
        r.setRunningCount(running);
        r.setTotalTokens(1000L);
        r.setAvgTokens(200L);
        r.setAvgFirstTokenMs(500L);
        r.setAvgDurationMs(2000L);
        r.setP50DurationMs(1800.4);
        r.setP95DurationMs(5000.6);
        return r;
    }

    @Test
    @DisplayName("成功率分母排除进行中的链路")
    void runningExcludedFromSuccessRateDenominator() {
        // 8 成功 + 2 失败 + 5 进行中：分母应为 10，成功率 80%
        when(agentTraceMapper.selectStats(eq(40L), any(LocalDateTime.class)))
                .thenReturn(row(15, 8, 2, 0, 5));
        when(agentTraceMapper.selectDailyStats(eq(40L), any(LocalDateTime.class)))
                .thenReturn(List.of());

        WorkbenchStatsVO vo = service.stats(40L, 7);

        assertThat(vo.successRate()).isEqualTo(80);
        assertThat(vo.runningCount()).isEqualTo(5);
        assertThat(vo.totalCount()).isEqualTo(15);
    }

    @Test
    @DisplayName("窗口内没有任何已结束链路时，成功率是 null 而不是 0")
    void successRateNullWhenNothingSettled() {
        when(agentTraceMapper.selectStats(eq(40L), any(LocalDateTime.class)))
                .thenReturn(row(3, 0, 0, 0, 3));
        when(agentTraceMapper.selectDailyStats(eq(40L), any(LocalDateTime.class)))
                .thenReturn(List.of());

        WorkbenchStatsVO vo = service.stats(40L, 7);

        assertThat(vo.successRate()).isNull();
        assertThat(vo.runningCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("中断单独计数，不计入失败")
    void abortedCountedSeparatelyFromFailed() {
        when(agentTraceMapper.selectStats(eq(40L), any(LocalDateTime.class)))
                .thenReturn(row(4, 2, 1, 1, 0));
        when(agentTraceMapper.selectDailyStats(eq(40L), any(LocalDateTime.class)))
                .thenReturn(List.of());

        WorkbenchStatsVO vo = service.stats(40L, 7);

        assertThat(vo.failedCount()).isEqualTo(1);
        assertThat(vo.abortedCount()).isEqualTo(1);
        // 分母 = 2 成功 + 1 失败 + 1 中断 = 4
        assertThat(vo.successRate()).isEqualTo(50);
    }

    @Test
    @DisplayName("日趋势补齐缺失日期，每天一个点")
    void dailyFilledForMissingDays() {
        LocalDate today = LocalDate.now();
        TraceDailyRow only = new TraceDailyRow();
        only.setDay(today.atStartOfDay());
        only.setTotalCount(4L);
        only.setFailedCount(1L);

        when(agentTraceMapper.selectStats(eq(40L), any(LocalDateTime.class)))
                .thenReturn(row(4, 3, 1, 0, 0));
        when(agentTraceMapper.selectDailyStats(eq(40L), any(LocalDateTime.class)))
                .thenReturn(List.of(only));

        WorkbenchStatsVO vo = service.stats(40L, 7);

        assertThat(vo.daily()).hasSize(7);
        // 最后一天是今天，有数据
        WorkbenchStatsVO.DailyPoint last = vo.daily().get(6);
        assertThat(last.day()).isEqualTo(today.toString());
        assertThat(last.count()).isEqualTo(4);
        assertThat(last.failed()).isEqualTo(1);
        // 其余日期补 0，而不是被跳过
        assertThat(vo.daily().get(0).count()).isZero();
        assertThat(vo.daily().get(5).count()).isZero();
    }

    @Test
    @DisplayName("days 超出 1..90 会被夹紧")
    void daysClamped() {
        when(agentTraceMapper.selectStats(eq(40L), any(LocalDateTime.class)))
                .thenReturn(row(0, 0, 0, 0, 0));
        when(agentTraceMapper.selectDailyStats(eq(40L), any(LocalDateTime.class)))
                .thenReturn(List.of());

        assertThat(service.stats(40L, 0).days()).isEqualTo(1);
        assertThat(service.stats(40L, -5).days()).isEqualTo(1);
        assertThat(service.stats(40L, 9999).days()).isEqualTo(90);
        assertThat(service.stats(40L, 30).days()).isEqualTo(30);
    }

    @Test
    @DisplayName("百分位耗时取整毫秒")
    void percentileRoundedToMillis() {
        when(agentTraceMapper.selectStats(eq(40L), any(LocalDateTime.class)))
                .thenReturn(row(2, 2, 0, 0, 0));
        when(agentTraceMapper.selectDailyStats(eq(40L), any(LocalDateTime.class)))
                .thenReturn(List.of());

        WorkbenchStatsVO vo = service.stats(40L, 7);

        assertThat(vo.p50DurationMs()).isEqualTo(1800L);
        assertThat(vo.p95DurationMs()).isEqualTo(5001L);
    }

    @Test
    @DisplayName("mapper 返回 null 时不抛异常，退化为全 0")
    void nullRowDegradesToZeros() {
        when(agentTraceMapper.selectStats(eq(40L), any(LocalDateTime.class))).thenReturn(null);
        when(agentTraceMapper.selectDailyStats(eq(40L), any(LocalDateTime.class)))
                .thenReturn(List.of());

        WorkbenchStatsVO vo = service.stats(40L, 7);

        assertThat(vo.totalCount()).isZero();
        assertThat(vo.successRate()).isNull();
        assertThat(vo.daily()).hasSize(7);
        assertThat(vo.daily().get(0).count()).isZero();
    }
}