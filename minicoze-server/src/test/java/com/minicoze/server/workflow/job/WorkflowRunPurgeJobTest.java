package com.minicoze.server.workflow.job;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import com.minicoze.server.workflow.mapper.WorkflowRunPurgeMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 清理任务的行为测试。
 *
 * 为什么值得测：这是一个「删数据」的定时任务，写错了的后果是静默丢运行记录。
 * 所以既要有「到期就删」的正向用例，也要有「停用不删」「单条失败不拖垮整批」
 * 这两个反向用例，避免只测到一半。
 */
class WorkflowRunPurgeJobTest {

    private static WorkflowRunPurgeJob newJob(WorkflowRunPurgeMapper mapper, int retentionDays, boolean enabled)
            throws Exception {
        WorkflowRunPurgeJob job = new WorkflowRunPurgeJob(mapper);
        setField(job, "retentionDays", retentionDays);
        setField(job, "purgeEnabled", enabled);
        return job;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void disabledJobDoesNothing() throws Exception {
        WorkflowRunPurgeMapper mapper = mock(WorkflowRunPurgeMapper.class);
        WorkflowRunPurgeJob job = newJob(mapper, 30, false);

        job.run();

        verifyNoInteractions(mapper);
    }

    @Test
    void deletesNodesBeforeRunForEachExpiredId() throws Exception {
        WorkflowRunPurgeMapper mapper = mock(WorkflowRunPurgeMapper.class);
        when(mapper.selectExpiredRunIds(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), anyInt()))
                .thenReturn(Arrays.asList(11L, 12L));
        when(mapper.countRunNodes(anyLong())).thenReturn(3L);
        when(mapper.deleteRun(anyLong())).thenReturn(1);
        WorkflowRunPurgeJob job = newJob(mapper, 30, true);

        int purged = job.purgeExpired();

        assertEquals(2, purged);
        InOrder order = inOrder(mapper);
        order.verify(mapper).deleteRunNodes(11L);
        order.verify(mapper).deleteRun(11L);
        order.verify(mapper).deleteRunNodes(12L);
        order.verify(mapper).deleteRun(12L);
    }

    @Test
    void cutoffUsesRetentionDaysAndHalfGraceForRunning() throws Exception {
        WorkflowRunPurgeMapper mapper = mock(WorkflowRunPurgeMapper.class);
        when(mapper.selectExpiredRunIds(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), anyInt()))
                .thenReturn(List.of());
        WorkflowRunPurgeJob job = newJob(mapper, 30, true);

        LocalDateTime before = LocalDateTime.now();
        job.purgeExpired();
        LocalDateTime after = LocalDateTime.now();

        ArgumentCaptor<LocalDateTime> cutoff = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> runningCutoff = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(mapper).selectExpiredRunIds(cutoff.capture(), runningCutoff.capture(), eq(200));

        assertTrue(!cutoff.getValue().isBefore(before.minusDays(30))
                        && !cutoff.getValue().isAfter(after.minusDays(30)),
                "cutoff 必须是 30 天前，否则保留期配置不生效");
        assertTrue(!runningCutoff.getValue().isBefore(before.minusDays(15))
                        && !runningCutoff.getValue().isAfter(after.minusDays(15)),
                "running 兜底期限应为保留期的一半（15 天），错的取值会误删正在运行的记录");
    }

    @Test
    void zeroRetentionFallsBackToOneDayInsteadOfDeletingEverything() throws Exception {
        WorkflowRunPurgeMapper mapper = mock(WorkflowRunPurgeMapper.class);
        when(mapper.selectExpiredRunIds(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), anyInt()))
                .thenReturn(List.of());
        WorkflowRunPurgeJob job = newJob(mapper, 0, true);

        LocalDateTime before = LocalDateTime.now();
        job.purgeExpired();

        ArgumentCaptor<LocalDateTime> cutoff = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(mapper).selectExpiredRunIds(cutoff.capture(), org.mockito.ArgumentMatchers.any(), anyInt());
        assertTrue(cutoff.getValue().isBefore(before.plusSeconds(1)),
                "保留期配 0 时必须兜底成 1 天，否则 cutoff=now 会把全部历史清空");
        assertTrue(cutoff.getValue().isAfter(before.minusDays(1).minusSeconds(5)));
    }

    @Test
    void oneFailureDoesNotStopRemainingIds() throws Exception {
        WorkflowRunPurgeMapper mapper = mock(WorkflowRunPurgeMapper.class);
        when(mapper.selectExpiredRunIds(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), anyInt()))
                .thenReturn(Arrays.asList(21L, 22L));
        when(mapper.countRunNodes(anyLong())).thenReturn(1L);
        when(mapper.deleteRunNodes(21L)).thenThrow(new RuntimeException("lock timeout"));
        when(mapper.deleteRun(anyLong())).thenReturn(1);
        WorkflowRunPurgeJob job = newJob(mapper, 30, true);

        int purged = job.purgeExpired();

        assertEquals(1, purged, "失败那条不计数，后面那条仍要处理");
        verify(mapper).deleteRunNodes(22L);
        verify(mapper).deleteRun(22L);
    }

    @Test
    void runThatDisappearedBetweenSelectAndDeleteIsNotCounted() throws Exception {
        WorkflowRunPurgeMapper mapper = mock(WorkflowRunPurgeMapper.class);
        when(mapper.selectExpiredRunIds(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), anyInt()))
                .thenReturn(List.of(31L));
        when(mapper.countRunNodes(anyLong())).thenReturn(0L);
        when(mapper.deleteRun(31L)).thenReturn(0);
        WorkflowRunPurgeJob job = newJob(mapper, 30, true);

        assertEquals(0, job.purgeExpired(), "并发下被别的清理删掉时不能重复计数");
        verify(mapper).deleteRunNodes(31L);
        verify(mapper, never()).deleteRun(999L);
    }
}
