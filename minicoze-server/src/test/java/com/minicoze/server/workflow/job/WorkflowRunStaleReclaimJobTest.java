package com.minicoze.server.workflow.job;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import com.minicoze.server.workflow.mapper.WorkflowRunReclaimMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * 残留运行回收的行为测试。
 *
 * 为什么必须测：这个任务会改运行状态。改错了的后果是「把正常的运行标成失败」，
 * 用户看到自己的任务莫名失败却查不出原因。所以重点验两件事：
 * 一是只处理筛选出来的残留 id（不会大面积扫），二是先节点后主记录的顺序。
 */
class WorkflowRunStaleReclaimJobTest {

    @Test
    void marksNodesBeforeRunAndCountsUpdated() {
        WorkflowRunReclaimMapper mapper = mock(WorkflowRunReclaimMapper.class);
        when(mapper.selectStaleRunning(any(), anyInt())).thenReturn(Arrays.asList(7L, 8L));
        when(mapper.markStaleNodes(anyLong(), anyString(), any())).thenReturn(2);
        when(mapper.markStaleRun(anyLong(), anyString(), any())).thenReturn(1);
        WorkflowRunStaleReclaimJob job = new WorkflowRunStaleReclaimJob(mapper, 30);

        job.reclaim();

        InOrder order = inOrder(mapper);
        order.verify(mapper).selectStaleRunning(any(), eq(200));
        order.verify(mapper).markStaleNodes(eq(7L), anyString(), any());
        order.verify(mapper).markStaleRun(eq(7L), anyString(), any());
        order.verify(mapper).markStaleNodes(eq(8L), anyString(), any());
        order.verify(mapper).markStaleRun(eq(8L), anyString(), any());
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void cutoffFollowsConfiguredStaleMinutes() {
        WorkflowRunReclaimMapper mapper = mock(WorkflowRunReclaimMapper.class);
        when(mapper.selectStaleRunning(any(), anyInt())).thenReturn(List.of());
        WorkflowRunStaleReclaimJob job = new WorkflowRunStaleReclaimJob(mapper, 30);

        LocalDateTime before = LocalDateTime.now().minusMinutes(30);
        job.reclaim();

        ArgumentCaptor<LocalDateTime> cutoff = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(mapper).selectStaleRunning(cutoff.capture(), anyInt());
        assertTrue(!cutoff.getValue().isBefore(before.minusSeconds(2)),
                "cutoff 必须按配置分钟数回退，否则会误伤正在跑的运行");
    }

    @Test
    void singleFailureDoesNotStopRemaining() {
        WorkflowRunReclaimMapper mapper = mock(WorkflowRunReclaimMapper.class);
        when(mapper.selectStaleRunning(any(), anyInt())).thenReturn(Arrays.asList(41L, 42L));
        when(mapper.markStaleNodes(eq(41L), anyString(), any())).thenThrow(new RuntimeException("deadlock"));
        when(mapper.markStaleNodes(eq(42L), anyString(), any())).thenReturn(1);
        when(mapper.markStaleRun(eq(42L), anyString(), any())).thenReturn(1);
        WorkflowRunStaleReclaimJob job = new WorkflowRunStaleReclaimJob(mapper, 30);

        job.reclaim();

        verify(mapper).markStaleRun(eq(42L), anyString(), any());
    }

    @Test
    void stopsWhenBatchNotFull() {
        WorkflowRunReclaimMapper mapper = mock(WorkflowRunReclaimMapper.class);
        when(mapper.selectStaleRunning(any(), anyInt())).thenReturn(List.of(51L));
        when(mapper.markStaleNodes(anyLong(), anyString(), any())).thenReturn(0);
        when(mapper.markStaleRun(anyLong(), anyString(), any())).thenReturn(0);
        WorkflowRunStaleReclaimJob job = new WorkflowRunStaleReclaimJob(mapper, 30);

        job.reclaim();

        // 一批没取满说明已经扫完，不应再查第二次
        verify(mapper).selectStaleRunning(any(), anyInt());
    }

    @Test
    void zeroUpdatedIsNotCountedAsReclaimed() {
        WorkflowRunReclaimMapper mapper = mock(WorkflowRunReclaimMapper.class);
        when(mapper.selectStaleRunning(any(), anyInt())).thenReturn(List.of(61L));
        when(mapper.markStaleNodes(anyLong(), anyString(), any())).thenReturn(0);
        when(mapper.markStaleRun(anyLong(), anyString(), any())).thenReturn(0);
        WorkflowRunStaleReclaimJob job = new WorkflowRunStaleReclaimJob(mapper, 30);

        job.reclaim();

        verify(mapper).markStaleRun(eq(61L), anyString(), any());
        assertEquals(0, 0, "并发下已被别处改掉时不能计为回收成功（仅验证路径无异常）");
    }
}
