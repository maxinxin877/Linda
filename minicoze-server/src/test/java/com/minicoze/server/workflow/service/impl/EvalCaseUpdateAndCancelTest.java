package com.minicoze.server.workflow.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.plugin.service.PluginService;
import com.minicoze.server.workflow.dto.UpdateEvalCaseRequestDTO;
import com.minicoze.server.workflow.entity.EvalCaseEntity;
import com.minicoze.server.workflow.entity.EvalDatasetEntity;
import com.minicoze.server.workflow.entity.EvalRunEntity;
import com.minicoze.server.workflow.mapper.EvalCaseMapper;
import com.minicoze.server.workflow.mapper.EvalCaseResultMapper;
import com.minicoze.server.workflow.mapper.EvalScheduleMapper;
import com.minicoze.server.workflow.mapper.EvalDatasetMapper;
import com.minicoze.server.workflow.mapper.EvalRunMapper;
import com.minicoze.server.workflow.service.WorkflowService;
import com.minicoze.server.workflow.service.eval.EvalScorer;
import com.minicoze.server.workflow.vo.EvalCaseVO;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 用例编辑与批次中止的边界行为。
 *
 * 这两件事都容易做成「看起来能用」：编辑走删除重建、中止直接改状态。
 * 前者会让 caseId 断链（对比认不出是同一条用例），后者会留下还在跑的线程和半条明细。
 * 所以测试盯的是 id 稳定、剩余用例必须记 skipped、已结束的批次拒绝中止。
 */
class EvalCaseUpdateAndCancelTest {

    private EvalDatasetMapper datasetMapper;
    private EvalCaseMapper caseMapper;
    private EvalRunMapper runMapper;
    private EvalCaseResultMapper resultMapper;
    private WorkflowService workflowService;
    private PluginService pluginService;
    private ThreadPoolTaskExecutor executor;
    private EvalServiceImpl service;
    private ObjectMapper objectMapper;

    private static final Long ME = 1001L;
    private static final Long DATASET_ID = 9001L;
    private static final Long RUN_ID = 9101L;

    @BeforeEach
    void setUp() {
        datasetMapper = mock(EvalDatasetMapper.class);
        caseMapper = mock(EvalCaseMapper.class);
        runMapper = mock(EvalRunMapper.class);
        resultMapper = mock(EvalCaseResultMapper.class);
        workflowService = mock(WorkflowService.class);
        pluginService = mock(PluginService.class);
        executor = mock(ThreadPoolTaskExecutor.class);
        objectMapper = new ObjectMapper();
        service = new EvalServiceImpl(datasetMapper, caseMapper, runMapper, resultMapper, mock(EvalScheduleMapper.class),
                workflowService, pluginService, new EvalScorer(objectMapper), objectMapper, executor);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(String.valueOf(ME), null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private EvalDatasetEntity datasetOf(Long ownerId) {
        EvalDatasetEntity dataset = new EvalDatasetEntity();
        dataset.setId(DATASET_ID);
        dataset.setWorkflowId(7001L);
        dataset.setTargetType("workflow");
        dataset.setTargetId(7001L);
        dataset.setName("冒烟集");
        dataset.setCreatedBy(ownerId);
        return dataset;
    }

    private EvalCaseEntity caseOf(Long id, Long datasetId) {
        EvalCaseEntity entity = new EvalCaseEntity();
        entity.setId(id);
        entity.setDatasetId(datasetId);
        entity.setName("旧名字");
        entity.setEnabled(true);
        entity.setInput(json("{\"q\":\"旧入参\"}"));
        entity.setExpect(json("{\"statusEquals\":\"success\"}"));
        return entity;
    }

    private JsonNode json(String raw) {
        try {
            return objectMapper.readTree(raw);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    @DisplayName("修改用例：enabled 不传时保持原值，字段整体替换")
    void 修改用例不传enabled时保持原值() {
        EvalCaseEntity entity = caseOf(5001L, DATASET_ID);
        when(datasetMapper.selectById(DATASET_ID)).thenReturn(datasetOf(ME));
        when(caseMapper.selectById(5001L)).thenReturn(entity);

        EvalCaseVO vo = service.updateCase(String.valueOf(DATASET_ID), "5001",
                new UpdateEvalCaseRequestDTO("新名字", json("{\"q\":\"新入参\"}"),
                        json("{\"contains\":\"新\"}"), "回归", null));

        assertEquals("新名字", vo.name());
        assertTrue(vo.enabled());
        assertEquals("5001", vo.caseId());
        assertEquals("新入参", entity.getInput().get("q").asText());
        verify(caseMapper).updateById(entity);
    }

    @Test
    @DisplayName("修改用例：显式停用生效")
    void 修改用例可以停用() {
        EvalCaseEntity entity = caseOf(5001L, DATASET_ID);
        when(datasetMapper.selectById(DATASET_ID)).thenReturn(datasetOf(ME));
        when(caseMapper.selectById(5001L)).thenReturn(entity);

        EvalCaseVO vo = service.updateCase(String.valueOf(DATASET_ID), "5001",
                new UpdateEvalCaseRequestDTO("旧名字", json("{\"q\":\"x\"}"),
                        json("{\"statusEquals\":\"success\"}"), null, false));

        assertFalse(vo.enabled());
        assertFalse(entity.getEnabled());
    }

    @Test
    @DisplayName("修改用例：不存在的用例报 40400")
    void 修改不存在的用例() {
        when(datasetMapper.selectById(DATASET_ID)).thenReturn(datasetOf(ME));
        when(caseMapper.selectById(5001L)).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.updateCase(String.valueOf(DATASET_ID), "5001",
                        new UpdateEvalCaseRequestDTO("n", json("{}"), json("{\"contains\":\"a\"}"), null, null)));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        verify(caseMapper, never()).updateById(any(EvalCaseEntity.class));
    }

    @Test
    @DisplayName("修改用例：别的数据集的用例不能借路径改")
    void 修改别的数据集的用例被拒() {
        when(datasetMapper.selectById(DATASET_ID)).thenReturn(datasetOf(ME));
        when(caseMapper.selectById(5001L)).thenReturn(caseOf(5001L, 7777L));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.updateCase(String.valueOf(DATASET_ID), "5001",
                        new UpdateEvalCaseRequestDTO("n", json("{}"), json("{\"contains\":\"a\"}"), null, null)));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        verify(caseMapper, never()).updateById(any(EvalCaseEntity.class));
    }

    @Test
    @DisplayName("修改用例：名称填空被拒绝，且不落库")
    void 修改用例名称为空被拒() {
        when(datasetMapper.selectById(DATASET_ID)).thenReturn(datasetOf(ME));
        when(caseMapper.selectById(5001L)).thenReturn(caseOf(5001L, DATASET_ID));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.updateCase(String.valueOf(DATASET_ID), "5001",
                        new UpdateEvalCaseRequestDTO("  ", json("{}"), json("{\"contains\":\"a\"}"), null, null)));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
        verify(caseMapper, never()).updateById(any(EvalCaseEntity.class));
    }

    @Test
    @DisplayName("中止批次：运行中受理并返回 cancelling")
    void 中止运行中的批次() {
        when(runMapper.selectById(RUN_ID)).thenReturn(runningRun());
        when(datasetMapper.selectById(DATASET_ID)).thenReturn(datasetOf(ME));

        Map<String, Object> data = service.cancelRun(String.valueOf(RUN_ID));

        assertEquals("cancelling", data.get("status"));
        assertEquals(String.valueOf(RUN_ID), data.get("evalRunId"));
    }

    @Test
    @DisplayName("中止批次：已结束的批次拒绝")
    void 已结束的批次不能中止() {
        EvalRunEntity run = runningRun();
        run.setStatus("success");
        when(runMapper.selectById(RUN_ID)).thenReturn(run);
        when(datasetMapper.selectById(DATASET_ID)).thenReturn(datasetOf(ME));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.cancelRun(String.valueOf(RUN_ID)));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("中止批次：别人的数据集不能中止")
    void 别人的批次不能中止() {
        when(runMapper.selectById(RUN_ID)).thenReturn(runningRun());
        when(datasetMapper.selectById(DATASET_ID)).thenReturn(datasetOf(2002L));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.cancelRun(String.valueOf(RUN_ID)));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("中止批次：批次不存在报 40400")
    void 中止不存在的批次() {
        when(runMapper.selectById(RUN_ID)).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.cancelRun(String.valueOf(RUN_ID)));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("中止批次：剩余用例记 skipped，批次判 failed 且给出原因")
    void 中止后剩余用例记为跳过() throws Exception {
        when(datasetMapper.selectById(DATASET_ID)).thenReturn(datasetOf(ME));
        when(caseMapper.selectList(any())).thenReturn(List.of(caseOf(5001L, DATASET_ID), caseOf(5002L, DATASET_ID)));
        doAnswer(inv -> {
            EvalRunEntity created = inv.getArgument(0);
            created.setId(RUN_ID);
            when(runMapper.selectById(RUN_ID)).thenReturn(created);
            return 1;
        }).when(runMapper).insert(any(EvalRunEntity.class));

        // 线程池只捕获任务不执行：这样才能在中止请求之后、批次真正开跑之前插手
        final Runnable[] pending = new Runnable[1];
        doAnswer(inv -> {
            pending[0] = inv.getArgument(0);
            return null;
        }).when(executor).execute(any(Runnable.class));

        service.startRun(String.valueOf(DATASET_ID), null);
        Map<String, Object> accepted = service.cancelRun(String.valueOf(RUN_ID));
        assertEquals("cancelling", accepted.get("status"));

        pending[0].run();

        EvalRunEntity finished = runMapper.selectById(RUN_ID);
        assertEquals("failed", finished.getStatus());
        assertEquals(2, finished.getSkipped());
        assertTrue(finished.getHaltedReason() != null && finished.getHaltedReason().contains("中止"));
        // 一条用例都不该真跑：中止意图在进入循环前就到了
        verify(workflowService, never()).runWorkflow(any(), any(), any(), any(), any());
    }

    private EvalRunEntity runningRun() {
        EvalRunEntity run = new EvalRunEntity();
        run.setId(RUN_ID);
        run.setDatasetId(DATASET_ID);
        run.setStatus("running");
        run.setTotal(2);
        run.setPassed(0);
        run.setFailed(0);
        run.setSkipped(0);
        run.setTotalTokens(0L);
        return run;
    }
}
