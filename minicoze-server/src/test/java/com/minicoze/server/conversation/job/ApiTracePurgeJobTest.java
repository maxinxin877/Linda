package com.minicoze.server.conversation.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

import com.minicoze.server.conversation.entity.AgentTraceEntity;
import com.minicoze.server.conversation.mapper.ApiTracePurgeMapper;

/**
 * 外部 SDK 链路保留期清理。
 *
 * 为什么单独测这组：清理任务是唯一会物理删除 trace 的代码路径，
 * 条件写错会把用户正在使用的链路一起删掉。这里每条用例都对着一个「会误删」的失败模式。
 */
@DisplayName("链路清理 - SDK 保留期")
class ApiTracePurgeJobTest {

    private ApiTracePurgeMapper mapper;
    private ApiTracePurgeJob job;

    @BeforeEach
    void setUp() {
        mapper = mock(ApiTracePurgeMapper.class);
        job = new ApiTracePurgeJob(mapper);
        setField(job, "retentionDays", 30);
        setField(job, "purgeEnabled", true);
    }

    private static void setField(Object target, String name, Object value) {
        try {
            java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static AgentTraceEntity trace(String traceId) {
        AgentTraceEntity entity = new AgentTraceEntity();
        entity.setTraceId(traceId);
        entity.setUserId(40L);
        entity.setAgentId(9001L);
        entity.setTraceSource("SDK_API");
        entity.setStartedAt(LocalDateTime.now().minusDays(40));
        return entity;
    }

    @Test
    @DisplayName("到期链路 -> 先删子表再删链路本体")
    void purgesChildrenBeforeParent() {
        when(mapper.selectExpiredSdkTraces(any(), any(), eq(500)))
                .thenReturn(List.of(trace("a".repeat(32))));
        when(mapper.deleteTrace(anyString())).thenReturn(1);

        assertThat(job.purgeExpired()).isEqualTo(1);

        // 顺序错了会留下悬空引用；用 InOrder 保证「子表先于主表」
        InOrder order = Mockito.inOrder(mapper);
        order.verify(mapper).deletePluginInvocations(anyString());
        order.verify(mapper).deleteRetrieveTraces(anyString());
        order.verify(mapper).deleteWorkflowRuns(anyString());
        order.verify(mapper).deleteApiCallLogs(anyString());
        order.verify(mapper).deleteTrace(anyString());
    }

    @Test
    @DisplayName("删除前先写审计，且审计记录下钻条数")
    void writesAuditBeforeDeleting() {
        when(mapper.selectExpiredSdkTraces(any(), any(), eq(500)))
                .thenReturn(List.of(trace("b".repeat(32))));
        when(mapper.countPluginInvocations(anyString())).thenReturn(2L);
        when(mapper.countRetrieveTraces(anyString())).thenReturn(3L);
        when(mapper.countWorkflowRuns(anyString())).thenReturn(1L);
        when(mapper.countApiCallLogs(anyString())).thenReturn(4L);
        when(mapper.deleteTrace(anyString())).thenReturn(1);

        job.purgeExpired();

        verify(mapper).insertPurgeLog(
                anyLong(),
                eq("b".repeat(32)),
                eq(40L),
                eq(9001L),
                eq("SDK_API"),
                eq(2L), eq(3L), eq(1L), eq(4L),
                any(), any());

        // 审计必须在删除之前，否则删完就写不进去了
        InOrder order = Mockito.inOrder(mapper);
        order.verify(mapper).insertPurgeLog(anyLong(), anyString(), anyLong(), anyLong(),
                anyString(), anyLong(), anyLong(), anyLong(), anyLong(), any(), any());
        order.verify(mapper).deleteTrace(anyString());
    }

    @Test
    @DisplayName("没有到期链路 -> 不产生任何删除")
    void nothingExpiredNoop() {
        when(mapper.selectExpiredSdkTraces(any(), any(), eq(500))).thenReturn(List.of());

        assertThat(job.purgeExpired()).isZero();

        verify(mapper, never()).deleteTrace(anyString());
        verify(mapper, never()).deletePluginInvocations(anyString());
    }

    @Test
    @DisplayName("单条失败不影响同批其他链路")
    void oneFailureDoesNotBlockBatch() {
        when(mapper.selectExpiredSdkTraces(any(), any(), eq(500)))
                .thenReturn(List.of(trace("c".repeat(32)), trace("d".repeat(32))));
        // 第一条抛异常，第二条正常
        when(mapper.deleteTrace("c".repeat(32))).thenThrow(new RuntimeException("boom"));
        when(mapper.deleteTrace("d".repeat(32))).thenReturn(1);

        assertThat(job.purgeExpired())
                .as("第一条失败后，第二条仍应被处理")
                .isEqualTo(1);
        verify(mapper).deleteTrace("d".repeat(32));
    }

    @Test
    @DisplayName("任务停用时 -> 完全不查库、不删除")
    void disabledSkipsEverything() {
        setField(job, "purgeEnabled", false);

        job.run();

        verify(mapper, never()).selectExpiredSdkTraces(any(), any(), any(Integer.class));
        verify(mapper, never()).deleteTrace(anyString());
    }

    @Test
    @DisplayName("保留期按配置换算，RUNNING 兜底时限早于保留期时限")
    void cutoffAndRunningCutoffFollowRetention() {
        setField(job, "retentionDays", 30);
        when(mapper.selectExpiredSdkTraces(any(), any(), eq(500))).thenReturn(List.of());

        job.purgeExpired();

        // RUNNING 兜底 = 保留期一半（30/2=15 天），必须早于主截止时间，
        // 否则「卡死的 RUNNING 链路」永远进不了候选集
        verify(mapper).selectExpiredSdkTraces(
                org.mockito.ArgumentMatchers.argThat(
                        cutoff -> cutoff != null
                                && Math.abs(
                                        java.time.Duration.between(
                                                cutoff, LocalDateTime.now().minusDays(30)).toMinutes()) < 2),
                org.mockito.ArgumentMatchers.argThat(
                        runningCutoff -> runningCutoff != null
                                && Math.abs(
                                        java.time.Duration.between(
                                                runningCutoff, LocalDateTime.now().minusDays(15)).toMinutes()) < 2),
                eq(500));
    }
}
