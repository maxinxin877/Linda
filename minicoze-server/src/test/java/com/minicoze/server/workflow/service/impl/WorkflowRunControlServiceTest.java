package com.minicoze.server.workflow.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.entity.WorkflowEntity;
import com.minicoze.server.workflow.entity.WorkflowRunEntity;
import com.minicoze.server.workflow.mapper.WorkflowMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunMapper;
import com.minicoze.server.workflow.service.engine.WorkflowRunCancellationRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 中止运行的服务层测试：归属、状态、参数三类拒绝条件必须都拦住。
 *
 * 为什么每条拒绝都要断言「没有登记」：登记一旦写进内存表，引擎就会在下一个节点
 * 无条件中断 —— 校验漏一条，别人就能中止我的运行，或者把一个已完成的运行改成 failed。
 */
class WorkflowRunControlServiceTest {

    private static final long USER_ID = 1001L;
    private static final long OTHER_USER_ID = 2002L;
    private static final long RUN_ID = 7001L;
    private static final long WORKFLOW_ID = 6001L;

    private WorkflowRunMapper runMapper;
    private WorkflowMapper workflowMapper;
    private WorkflowRunCancellationRegistry registry;
    private WorkflowRunControlServiceImpl service;

    @BeforeEach
    void setUp() {
        runMapper = mock(WorkflowRunMapper.class);
        workflowMapper = mock(WorkflowMapper.class);
        registry = new WorkflowRunCancellationRegistry();
        service = new WorkflowRunControlServiceImpl(runMapper, workflowMapper, registry);
    }

    private WorkflowRunEntity run(String status) {
        WorkflowRunEntity run = new WorkflowRunEntity();
        run.setId(RUN_ID);
        run.setWorkflowId(WORKFLOW_ID);
        run.setStatus(status);
        return run;
    }

    private WorkflowEntity workflow(long createdBy) {
        WorkflowEntity workflow = new WorkflowEntity();
        workflow.setId(WORKFLOW_ID);
        workflow.setCreatedBy(createdBy);
        return workflow;
    }

    @Test
    void running的运行能登记中止并返回cancelling() {
        when(runMapper.selectById(RUN_ID)).thenReturn(run("running"));
        when(workflowMapper.selectById(WORKFLOW_ID)).thenReturn(workflow(USER_ID));

        Map<String, Object> data = service.cancelRun(USER_ID, String.valueOf(RUN_ID));

        assertEquals(String.valueOf(RUN_ID), data.get("runId"));
        assertEquals("cancelling", data.get("status"));
        assertTrue(registry.isRequested(RUN_ID), "应把中止请求登记给引擎");
    }

    @Test
    void 已结束的运行拒绝中止且不登记() {
        when(runMapper.selectById(RUN_ID)).thenReturn(run("success"));
        when(workflowMapper.selectById(WORKFLOW_ID)).thenReturn(workflow(USER_ID));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.cancelRun(USER_ID, String.valueOf(RUN_ID)));

        assertEquals(ErrorCode.PARAM_INVALID.getCode(), error.getCode());
        assertTrue(error.getMessage().contains("不能中止"), "实际: " + error.getMessage());
        assertFalse(registry.isRequested(RUN_ID));
    }

    @Test
    void 别人的运行返回40400且不暴露存在性() {
        when(runMapper.selectById(RUN_ID)).thenReturn(run("running"));
        when(workflowMapper.selectById(WORKFLOW_ID)).thenReturn(workflow(OTHER_USER_ID));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.cancelRun(USER_ID, String.valueOf(RUN_ID)));

        assertEquals(ErrorCode.NOT_FOUND.getCode(), error.getCode());
        assertEquals("运行记录不存在: " + RUN_ID, error.getMessage());
        assertFalse(registry.isRequested(RUN_ID));
    }

    @Test
    void 系统内置工作流的运行允许中止() {
        when(runMapper.selectById(RUN_ID)).thenReturn(run("running"));
        when(workflowMapper.selectById(WORKFLOW_ID)).thenReturn(workflow(0L));

        service.cancelRun(USER_ID, String.valueOf(RUN_ID));

        assertTrue(registry.isRequested(RUN_ID));
    }

    @Test
    void 运行不存在返回40400() {
        when(runMapper.selectById(RUN_ID)).thenReturn(null);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.cancelRun(USER_ID, String.valueOf(RUN_ID)));

        assertEquals(ErrorCode.NOT_FOUND.getCode(), error.getCode());
        verify(workflowMapper, never()).selectById(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void 运行ID不是数字时报参数错误() {
        BusinessException error = assertThrows(BusinessException.class,
                () -> service.cancelRun(USER_ID, "abc"));

        assertEquals(ErrorCode.PARAM_INVALID.getCode(), error.getCode());
        assertTrue(error.getMessage().contains("不是合法的数字"), "实际: " + error.getMessage());
        verify(runMapper, never()).selectById(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void 未登录直接拒绝() {
        BusinessException error = assertThrows(BusinessException.class,
                () -> service.cancelRun(null, String.valueOf(RUN_ID)));

        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), error.getCode());
    }
}
