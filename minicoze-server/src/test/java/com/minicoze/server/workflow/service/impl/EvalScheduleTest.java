package com.minicoze.server.workflow.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.plugin.service.PluginService;
import com.minicoze.server.workflow.dto.CreateEvalScheduleRequestDTO;
import com.minicoze.server.workflow.entity.EvalCaseEntity;
import com.minicoze.server.workflow.entity.EvalDatasetEntity;
import com.minicoze.server.workflow.entity.EvalRunEntity;
import com.minicoze.server.workflow.entity.EvalScheduleEntity;
import com.minicoze.server.workflow.mapper.EvalCaseMapper;
import com.minicoze.server.workflow.mapper.EvalCaseResultMapper;
import com.minicoze.server.workflow.mapper.EvalDatasetMapper;
import com.minicoze.server.workflow.mapper.EvalRunMapper;
import com.minicoze.server.workflow.mapper.EvalScheduleMapper;
import com.minicoze.server.workflow.service.WorkflowService;
import com.minicoze.server.workflow.service.eval.EvalScorer;
import com.minicoze.server.workflow.vo.EvalScheduleVO;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 定时评测的行为。
 *
 * 关键一条是「调度线程没有登录身份」：这条路径曾经直接 40100 —— 因为复用了一句带归属校验的
 * 取数据集方法。测试必须真的清掉 SecurityContext 才能按住它。
 */
class EvalScheduleTest {

    private EvalDatasetMapper datasetMapper;
    private EvalCaseMapper caseMapper;
    private EvalRunMapper runMapper;
    private EvalCaseResultMapper resultMapper;
    private EvalScheduleMapper scheduleMapper;
    private ThreadPoolTaskExecutor executor;
    private EvalServiceImpl service;

    private static final Long ME = 1001L;
    private static final Long DATASET_ID = 9001L;
    private static final Long SCHEDULE_ID = 9201L;

    @BeforeEach
    void setUp() {
        datasetMapper = mock(EvalDatasetMapper.class);
        caseMapper = mock(EvalCaseMapper.class);
        runMapper = mock(EvalRunMapper.class);
        resultMapper = mock(EvalCaseResultMapper.class);
        scheduleMapper = mock(EvalScheduleMapper.class);
        executor = mock(ThreadPoolTaskExecutor.class);
        ObjectMapper objectMapper = new ObjectMapper();
        service = new EvalServiceImpl(datasetMapper, caseMapper, runMapper, resultMapper, scheduleMapper,
                mock(WorkflowService.class), mock(PluginService.class),
                new EvalScorer(objectMapper), objectMapper, executor);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(String.valueOf(ME), null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private EvalDatasetEntity datasetOf(String targetType) {
        EvalDatasetEntity dataset = new EvalDatasetEntity();
        dataset.setId(DATASET_ID);
        dataset.setWorkflowId(7001L);
        dataset.setTargetId(7001L);
        dataset.setTargetType(targetType);
        dataset.setName("冒烟集");
        dataset.setCreatedBy(ME);
        return dataset;
    }

    private EvalScheduleEntity scheduleOf(int intervalMinutes) {
        EvalScheduleEntity entity = new EvalScheduleEntity();
        entity.setId(SCHEDULE_ID);
        entity.setDatasetId(DATASET_ID);
        entity.setName("每日回归");
        entity.setIntervalMinutes(intervalMinutes);
        entity.setEnabled(true);
        entity.setNextRunAt(LocalDateTime.now().minusMinutes(1));
        entity.setCreatedBy(ME);
        return entity;
    }

    private EvalCaseEntity enabledCase() {
        EvalCaseEntity entity = new EvalCaseEntity();
        entity.setId(5001L);
        entity.setDatasetId(DATASET_ID);
        entity.setName("用例一");
        entity.setEnabled(true);
        entity.setInput(new ObjectMapper().createObjectNode().put("q", "x"));
        entity.setExpect(new ObjectMapper().createObjectNode().put("statusEquals", "success"));
        return entity;
    }

    @Test
    @DisplayName("调度线程没有登录身份也能触发，并把下次时间推后")
    void 没有登录身份也能跑定时任务() {
        when(scheduleMapper.selectList(any())).thenReturn(List.of(scheduleOf(5)));
        when(datasetMapper.selectById(DATASET_ID)).thenReturn(datasetOf("workflow"));
        when(caseMapper.selectList(any())).thenReturn(List.of(enabledCase()));
        doAnswer(inv -> {
            EvalRunEntity run = inv.getArgument(0);
            run.setId(8888L);
            return 1;
        }).when(runMapper).insert(any(EvalRunEntity.class));

        // 关键：清掉身份，模拟 @Scheduled 线程
        SecurityContextHolder.clearContext();

        int triggered = service.runDueSchedules();

        assertEquals(1, triggered);
        verify(runMapper).insert(any(EvalRunEntity.class));
        assertNotNull(scheduleOf(5));
        // 下次时间必须往后推，否则 60 秒后又会重跑一次
        org.mockito.ArgumentCaptor<EvalScheduleEntity> captor =
                org.mockito.ArgumentCaptor.forClass(EvalScheduleEntity.class);
        verify(scheduleMapper).updateById(captor.capture());
        assertTrue(captor.getValue().getNextRunAt().isAfter(LocalDateTime.now()));
        assertEquals(8888L, captor.getValue().getLastRunId());
    }

    @Test
    @DisplayName("数据集已删除时跳过触发，并且照样推后下次时间")
    void 数据集删除时不触发() {
        when(scheduleMapper.selectList(any())).thenReturn(List.of(scheduleOf(5)));
        EvalDatasetEntity deleted = datasetOf("workflow");
        deleted.setDeletedAt(LocalDateTime.now());
        when(datasetMapper.selectById(DATASET_ID)).thenReturn(deleted);
        SecurityContextHolder.clearContext();

        int triggered = service.runDueSchedules();

        assertEquals(0, triggered);
        verify(runMapper, org.mockito.Mockito.never()).insert(any(EvalRunEntity.class));
        verify(scheduleMapper).updateById(any(EvalScheduleEntity.class));
    }

    @Test
    @DisplayName("插件评测集不支持定时跑")
    void 插件数据集不支持定时() {
        when(datasetMapper.selectById(DATASET_ID)).thenReturn(datasetOf("plugin"));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createSchedule(new CreateEvalScheduleRequestDTO(
                        String.valueOf(DATASET_ID), "x", 10, null)));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("间隔过小被抬到 5 分钟，过大被压到一周")
    void 间隔会被钳位() {
        when(datasetMapper.selectById(DATASET_ID)).thenReturn(datasetOf("workflow"));
        EvalScheduleVO tooSmall = service.createSchedule(new CreateEvalScheduleRequestDTO(
                String.valueOf(DATASET_ID), "x", 1, null));
        assertEquals(5, tooSmall.intervalMinutes());
        EvalScheduleVO tooLarge = service.createSchedule(new CreateEvalScheduleRequestDTO(
                String.valueOf(DATASET_ID), "x", 999999, null));
        assertEquals(10080, tooLarge.intervalMinutes());
    }

    @Test
    @DisplayName("删除是软删并停用，不会真的抹掉历史")
    void 删除定时配置是软删() {
        when(datasetMapper.selectById(DATASET_ID)).thenReturn(datasetOf("workflow"));
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(scheduleOf(5));

        service.deleteSchedule(String.valueOf(SCHEDULE_ID));

        org.mockito.ArgumentCaptor<EvalScheduleEntity> captor =
                org.mockito.ArgumentCaptor.forClass(EvalScheduleEntity.class);
        verify(scheduleMapper).updateById(captor.capture());
        assertNotNull(captor.getValue().getDeletedAt());
        assertEquals(Boolean.FALSE, captor.getValue().getEnabled());
    }
}
