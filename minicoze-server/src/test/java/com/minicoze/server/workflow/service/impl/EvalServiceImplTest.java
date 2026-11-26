package com.minicoze.server.workflow.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.plugin.service.PluginService;
import com.minicoze.server.workflow.dto.CreateEvalCaseRequestDTO;
import com.minicoze.server.workflow.dto.CreateEvalDatasetRequestDTO;
import com.minicoze.server.workflow.dto.CreatePluginEvalDatasetRequestDTO;
import com.minicoze.server.workflow.dto.ImportEvalCasesRequestDTO;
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
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 评测服务的边界行为。
 *
 * 这些用例都是「防错」性质的：导入到一半失败、批次空跑、别人的数据集被读到 ——
 * 任何一种跑穿了都不会报错，只会让报告变得不可信，所以必须有测试按住。
 */
class EvalServiceImplTest {

    private EvalDatasetMapper datasetMapper;
    private EvalCaseMapper caseMapper;
    private EvalRunMapper runMapper;
    private EvalCaseResultMapper resultMapper;
    private WorkflowService workflowService;
    private PluginService pluginService;
    private ThreadPoolTaskExecutor executor;
    private EvalServiceImpl service;

    private static final Long ME = 1001L;

    @BeforeEach
    void setUp() {
        datasetMapper = mock(EvalDatasetMapper.class);
        caseMapper = mock(EvalCaseMapper.class);
        runMapper = mock(EvalRunMapper.class);
        resultMapper = mock(EvalCaseResultMapper.class);
        workflowService = mock(WorkflowService.class);
        pluginService = mock(PluginService.class);
        executor = mock(ThreadPoolTaskExecutor.class);
        service = new EvalServiceImpl(datasetMapper, caseMapper, runMapper, resultMapper, mock(EvalScheduleMapper.class),
                workflowService, pluginService, new EvalScorer(new ObjectMapper()), new ObjectMapper(), executor);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(String.valueOf(ME), null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private EvalDatasetEntity datasetOf(Long ownerId) {
        EvalDatasetEntity dataset = new EvalDatasetEntity();
        dataset.setId(9001L);
        dataset.setWorkflowId(7001L);
        dataset.setName("冒烟集");
        dataset.setCreatedBy(ownerId);
        return dataset;
    }

    private CreateEvalCaseRequestDTO caseOf(String name, String input, String expect) {
        try {
            ObjectMapper mapper = new ObjectMapper();
            return new CreateEvalCaseRequestDTO(name, mapper.readTree(input), mapper.readTree(expect), null);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void 数据集名称不能为空() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createDataset(new CreateEvalDatasetRequestDTO("7001", "  ", null)));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
        verify(datasetMapper, never()).insert(any(EvalDatasetEntity.class));
    }

    @Test
    void 创建数据集要借工作流的归属校验() {
        when(workflowService.getWorkflowDetail("7001"))
                .thenThrow(new BusinessException(ErrorCode.FORBIDDEN, "无权访问该工作流"));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createDataset(new CreateEvalDatasetRequestDTO("7001", "冒烟集", null)));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
        verify(datasetMapper, never()).insert(any(EvalDatasetEntity.class));
    }

    @Test
    void 别人的数据集读不到() {
        when(datasetMapper.selectById(9001L)).thenReturn(datasetOf(2002L));
        BusinessException ex = assertThrows(BusinessException.class, () -> service.listCases("9001"));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
    }

    @Test
    void 导入含非法用例时一条都不写() {
        when(datasetMapper.selectById(9001L)).thenReturn(datasetOf(ME));
        List<CreateEvalCaseRequestDTO> items = new ArrayList<>();
        items.add(caseOf("合法用例", "{\"q\":\"退款\"}", "{\"contains\":\"退款\"}"));
        items.add(caseOf("期望为空", "{\"q\":\"退款\"}", "{}"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.importCases("9001", new ImportEvalCasesRequestDTO(items)));
        assertTrue(ex.getMessage().contains("第 2 条用例不合法"), "要指出是第几条：" + ex.getMessage());
        verify(caseMapper, never()).insert(any(EvalCaseEntity.class));
    }

    @Test
    void 导入超过上限直接拒绝() {
        when(datasetMapper.selectById(9001L)).thenReturn(datasetOf(ME));
        List<CreateEvalCaseRequestDTO> items = new ArrayList<>();
        for (int i = 0; i < 201; i++) {
            items.add(caseOf("用例" + i, "{\"q\":\"x\"}", "{\"contains\":\"x\"}"));
        }
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.importCases("9001", new ImportEvalCasesRequestDTO(items)));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
        verify(caseMapper, never()).insert(any(EvalCaseEntity.class));
    }

    @Test
    void 用例入参必须是对象() {
        when(datasetMapper.selectById(9001L)).thenReturn(datasetOf(ME));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createCase("9001", caseOf("数组入参", "[\"a\"]", "{\"contains\":\"a\"}")));
        assertTrue(ex.getMessage().contains("JSON 对象"), ex.getMessage());
    }

    @Test
    void 没有启用用例时不建批次() {
        when(datasetMapper.selectById(9001L)).thenReturn(datasetOf(ME));
        when(caseMapper.selectList(any())).thenReturn(List.of());

        BusinessException ex = assertThrows(BusinessException.class, () -> service.startRun("9001", null));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
        verify(runMapper, never()).insert(any(EvalRunEntity.class));
        verify(executor, never()).execute(any());
    }

    @Test
    void 有用例时建批次并立刻交给线程池() {
        when(datasetMapper.selectById(9001L)).thenReturn(datasetOf(ME));
        EvalCaseEntity one = new EvalCaseEntity();
        one.setId(8001L);
        one.setDatasetId(9001L);
        one.setName("用例1");
        when(caseMapper.selectList(any())).thenReturn(List.of(one));
        when(runMapper.insert(any(EvalRunEntity.class))).thenAnswer(invocation -> {
            EvalRunEntity row = invocation.getArgument(0);
            row.setId(6001L);
            return 1;
        });

        service.startRun("9001", 3);

        ArgumentCaptor<EvalRunEntity> captor = ArgumentCaptor.forClass(EvalRunEntity.class);
        verify(runMapper).insert(captor.capture());
        assertEquals("running", captor.getValue().getStatus());
        assertEquals(1, captor.getValue().getTotal());
        // 立即返回是契约的一部分：前端拿到 evalRunId 就开始轮询，不能等批次跑完
        verify(executor).execute(any());
    }

    @Test
    void 插件数据集要借插件的归属校验() {
        when(pluginService.getPluginDetail("5001"))
                .thenThrow(new BusinessException(ErrorCode.FORBIDDEN, "无权访问该插件"));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createPluginDataset(
                        new CreatePluginEvalDatasetRequestDTO("5001", "weather__get_weather", "天气工具集", null)));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
        // 校验没过就不能落库：否则等于允许给别人的插件建评测集并向其流水写记录
        verify(datasetMapper, never()).insert(any(EvalDatasetEntity.class));
    }

    @Test
    void 插件数据集缺工具编码时拒绝() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createPluginDataset(
                        new CreatePluginEvalDatasetRequestDTO("5001", "  ", "天气工具集", null)));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
        verify(pluginService, never()).getPluginDetail(any());
        verify(datasetMapper, never()).insert(any(EvalDatasetEntity.class));
    }

    @Test
    void 工作流数据集不能跑插件批次() {
        when(datasetMapper.selectById(9001L)).thenReturn(datasetOf(ME));
        BusinessException ex = assertThrows(BusinessException.class, () -> service.startPluginRun("9001", null));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("/eval/datasets/{id}/runs"), ex.getMessage());
        verify(runMapper, never()).insert(any(EvalRunEntity.class));
    }

    @Test
    void 插件批次要记下目标工具并交给线程池() {
        EvalDatasetEntity pluginDataset = datasetOf(ME);
        pluginDataset.setWorkflowId(null);
        pluginDataset.setTargetType("plugin");
        pluginDataset.setTargetId(5001L);
        pluginDataset.setToolCode("weather__get_weather");
        when(datasetMapper.selectById(9001L)).thenReturn(pluginDataset);
        EvalCaseEntity one = new EvalCaseEntity();
        one.setId(8001L);
        one.setDatasetId(9001L);
        one.setName("杭州天气");
        when(caseMapper.selectList(any())).thenReturn(List.of(one));
        when(runMapper.insert(any(EvalRunEntity.class))).thenAnswer(invocation -> {
            EvalRunEntity row = invocation.getArgument(0);
            row.setId(6001L);
            return 1;
        });

        service.startPluginRun("9001", null);

        ArgumentCaptor<EvalRunEntity> captor = ArgumentCaptor.forClass(EvalRunEntity.class);
        verify(runMapper).insert(captor.capture());
        assertEquals("running", captor.getValue().getStatus());
        assertEquals("plugin", captor.getValue().getTargetType());
        assertEquals(5001L, captor.getValue().getPluginId());
        assertEquals("weather__get_weather", captor.getValue().getToolCode());
        verify(executor).execute(any());
    }
}
