package com.minicoze.server.workflow.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.plugin.service.PluginService;
import com.minicoze.server.workflow.entity.EvalCaseEntity;
import com.minicoze.server.workflow.entity.EvalCaseResultEntity;
import com.minicoze.server.workflow.entity.EvalDatasetEntity;
import com.minicoze.server.workflow.entity.EvalRunEntity;
import com.minicoze.server.workflow.mapper.EvalCaseMapper;
import com.minicoze.server.workflow.mapper.EvalCaseResultMapper;
import com.minicoze.server.workflow.mapper.EvalScheduleMapper;
import com.minicoze.server.workflow.mapper.EvalDatasetMapper;
import com.minicoze.server.workflow.mapper.EvalRunMapper;
import com.minicoze.server.workflow.service.WorkflowService;
import com.minicoze.server.workflow.service.eval.EvalScorer;
import com.minicoze.server.workflow.vo.EvalCompareVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 评测对比的回归测试。
 *
 * 重点不在「算得对」，而在「分类对」：regressed 与 fixed 说反了会直接误导排查方向，
 * 而这类错误在总数上完全看不出来（passed 差值一样）。
 */
class EvalCompareServiceTest {

    private static final long USER_ID = 1001L;
    private static final long DATASET_ID = 9001L;
    private static final long OTHER_DATASET_ID = 9002L;

    private EvalDatasetMapper datasetMapper;
    private EvalCaseMapper caseMapper;
    private EvalRunMapper runMapper;
    private EvalCaseResultMapper resultMapper;
    private EvalServiceImpl service;

    @BeforeEach
    void setUp() {
        datasetMapper = mock(EvalDatasetMapper.class);
        caseMapper = mock(EvalCaseMapper.class);
        runMapper = mock(EvalRunMapper.class);
        resultMapper = mock(EvalCaseResultMapper.class);
        service = new EvalServiceImpl(
                datasetMapper,
                caseMapper,
                runMapper,
                resultMapper,
                mock(EvalScheduleMapper.class),
                mock(WorkflowService.class),
                mock(PluginService.class),
                new EvalScorer(new ObjectMapper()),
                new ObjectMapper(),
                mock(ThreadPoolTaskExecutor.class));

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(String.valueOf(USER_ID), null, List.of()));
        when(datasetMapper.selectById(DATASET_ID)).thenReturn(dataset(USER_ID));
        when(datasetMapper.selectById(OTHER_DATASET_ID)).thenReturn(dataset(USER_ID));
        when(caseMapper.selectById(any())).thenReturn(new EvalCaseEntity());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private EvalDatasetEntity dataset(long createdBy) {
        EvalDatasetEntity entity = new EvalDatasetEntity();
        entity.setId(DATASET_ID);
        entity.setTargetType("workflow");
        entity.setWorkflowId(7001L);
        entity.setCreatedBy(createdBy);
        return entity;
    }

    private EvalRunEntity run(long id, long datasetId, int passed, int failed, int skipped, long tokens) {
        EvalRunEntity entity = new EvalRunEntity();
        entity.setId(id);
        entity.setDatasetId(datasetId);
        entity.setTargetType("workflow");
        entity.setStatus("success");
        entity.setTotal(passed + failed + skipped);
        entity.setPassed(passed);
        entity.setFailed(failed);
        entity.setSkipped(skipped);
        entity.setTotalTokens(tokens);
        return entity;
    }

    private EvalCaseResultEntity row(long caseId, String name, String status, boolean passed, Integer ms, Long tokens) {
        EvalCaseResultEntity entity = new EvalCaseResultEntity();
        entity.setCaseId(caseId);
        entity.setCaseName(name);
        entity.setStatus(status);
        entity.setPassed(passed);
        entity.setDurationMs(ms);
        entity.setTotalTokens(tokens);
        return entity;
    }

    @Test
    void 逐条分类出回归与修复() {
        EvalRunEntity base = run(1L, DATASET_ID, 2, 1, 0, 100L);
        EvalRunEntity target = run(2L, DATASET_ID, 2, 1, 0, 160L);
        when(runMapper.selectById(1L)).thenReturn(base);
        when(runMapper.selectById(2L)).thenReturn(target);
        when(resultMapper.selectList(any())).thenReturn(List.of(
                        row(11L, "A", "success", true, 100, 10L),
                        row(12L, "B", "success", true, 120, 12L),
                        row(13L, "C", "failed", false, 80, 0L)),
                List.of(
                        row(11L, "A", "failed", false, 90, 8L),
                        row(12L, "B", "success", true, 130, 15L),
                        row(13L, "C", "success", true, 70, 5L)));

        EvalCompareVO vo = service.compareRuns("1", "2");

        assertEquals(1, vo.regressed(), "A 从通过变失败，是回归");
        assertEquals(1, vo.fixed(), "C 从失败变通过，是修复");
        assertEquals(3, vo.cases().size());
        assertEquals("regressed", vo.cases().get(0).change());
        assertEquals("unchanged", vo.cases().get(1).change());
        assertEquals("fixed", vo.cases().get(2).change());
        assertEquals(0, vo.delta().passed());
        assertEquals(0, vo.delta().failed());
        assertEquals(60L, vo.delta().totalTokens());
        // 逐条也要带各自的耗时与 token，前端才能画「变慢了多少」
        assertEquals(120, vo.cases().get(1).baseDurationMs());
        assertEquals(130, vo.cases().get(1).targetDurationMs());
    }

    @Test
    void 只在一边存在的用例分别标记() {
        when(runMapper.selectById(1L)).thenReturn(run(1L, DATASET_ID, 1, 0, 0, 10L));
        when(runMapper.selectById(2L)).thenReturn(run(2L, DATASET_ID, 1, 0, 0, 20L));
        when(resultMapper.selectList(any())).thenReturn(
                List.of(row(11L, "旧用例", "success", true, 10, 10L)),
                List.of(row(21L, "新用例", "success", true, 20, 20L)));

        EvalCompareVO vo = service.compareRuns("1", "2");

        assertEquals(2, vo.cases().size());
        assertEquals("onlyInBase", vo.cases().get(0).change());
        assertNull(vo.cases().get(0).targetStatus());
        assertEquals("onlyInTarget", vo.cases().get(1).change());
        assertNull(vo.cases().get(1).baseStatus());
    }

    @Test
    void 不同评测集的两个批次拒绝对比() {
        when(runMapper.selectById(1L)).thenReturn(run(1L, DATASET_ID, 1, 0, 0, 0L));
        when(runMapper.selectById(2L)).thenReturn(run(2L, OTHER_DATASET_ID, 1, 0, 0, 0L));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.compareRuns("1", "2"));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), error.getCode());
        assertEquals(true, error.getMessage().contains("同一个评测集"));
    }

    @Test
    void 同一批次不能和自己对比() {
        when(runMapper.selectById(1L)).thenReturn(run(1L, DATASET_ID, 1, 0, 0, 0L));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.compareRuns("1", "1"));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), error.getCode());
    }

    @Test
    void 批次不存在返回找不到() {
        when(runMapper.selectById(404L)).thenReturn(null);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.compareRuns("404", "1"));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), error.getCode());
    }

    @Test
    void 别人的评测集不能对比() {
        EvalDatasetEntity others = dataset(2002L);
        when(datasetMapper.selectById(DATASET_ID)).thenReturn(others);
        when(runMapper.selectById(1L)).thenReturn(run(1L, DATASET_ID, 1, 0, 0, 0L));
        when(runMapper.selectById(2L)).thenReturn(run(2L, DATASET_ID, 1, 0, 0, 0L));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.compareRuns("1", "2"));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), error.getCode());
    }

    @Test
    void 通过率只按判过分的用例算且skipped不计入回归() {
        when(runMapper.selectById(1L)).thenReturn(run(1L, DATASET_ID, 1, 1, 2, 0L));
        when(runMapper.selectById(2L)).thenReturn(run(2L, DATASET_ID, 2, 0, 2, 0L));
        when(resultMapper.selectList(any())).thenReturn(
                List.of(row(11L, "A", "success", true, 10, 0L),
                        row(12L, "B", "failed", false, 10, 0L),
                        row(13L, "C", "skipped", false, null, 0L)),
                List.of(row(11L, "A", "success", true, 10, 0L),
                        row(12L, "B", "success", true, 10, 0L),
                        row(13L, "C", "skipped", false, null, 0L)));

        EvalCompareVO vo = service.compareRuns("1", "2");

        assertEquals(0.5d, vo.base().passRate(), 0.0001d);
        assertEquals(1.0d, vo.target().passRate(), 0.0001d);
        assertEquals(0.5d, vo.delta().passRate(), 0.0001d);
        assertEquals(0, vo.regressed());
        assertEquals(1, vo.fixed());
        assertEquals("unchanged", vo.cases().get(2).change());
    }
}
