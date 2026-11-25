package com.minicoze.server.workflow.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.entity.WorkflowEntity;
import com.minicoze.server.workflow.entity.WorkflowRunEntity;
import com.minicoze.server.workflow.mapper.WorkflowMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunNodeMapper;
import com.minicoze.server.workflow.service.impl.WorkflowRunQueryServiceImpl;

import org.apache.ibatis.builder.MapperBuilderAssistant;

/**
 * 运行记录列表的行为测试。
 *
 * 钉的都是"错了但不会报错"的点：
 * - 归属反推漏了会把别人的运行记录展示给当前用户（安全），
 *   所以两个"空结果"用例必须是「连 run 表都不查」，而不是"查了再过滤"；
 * - status 传错值必须报 40000，静默忽略会让用户以为筛选生效（前端看到的是全量数据）；
 * - 未结束的运行 durationMs 必须是 null，0 会显示成"瞬间完成"。
 */
class WorkflowRunListQueryTest {

    private static final long USER_ID = 1001L;

    static {
        // 纯 Mockito 单测没有 MyBatis 上下文，LambdaQueryWrapper 里的字段名解析需要先注册表信息，
        // 否则报 MybatisPlus can not find lambda cache for this entity。
        if (TableInfoHelper.getTableInfo(WorkflowEntity.class) == null) {
            TableInfoHelper.initTableInfo(
                    new MapperBuilderAssistant(new MybatisConfiguration(), ""), WorkflowEntity.class);
        }
        if (TableInfoHelper.getTableInfo(WorkflowRunEntity.class) == null) {
            TableInfoHelper.initTableInfo(
                    new MapperBuilderAssistant(new MybatisConfiguration(), ""), WorkflowRunEntity.class);
        }
    }

    private final WorkflowRunMapper runMapper = Mockito.mock(WorkflowRunMapper.class);
    private final WorkflowRunNodeMapper nodeMapper = Mockito.mock(WorkflowRunNodeMapper.class);
    private final WorkflowMapper workflowMapper = Mockito.mock(WorkflowMapper.class);
    private final WorkflowRunQueryService service =
            new WorkflowRunQueryServiceImpl(runMapper, nodeMapper, workflowMapper, new ObjectMapper());

    @Test
    @DisplayName("当前用户一个工作流都没有时返回空页，且不去查运行表")
    void returnsEmptyPageWhenUserHasNoWorkflow() {
        when(workflowMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> data = service.listRuns(USER_ID, null, null, 1, 20);

        assertThat(data.get("total")).isEqualTo(0L);
        assertThat((List<?>) data.get("list")).isEmpty();
        verify(runMapper, never()).selectPage(any(), any());
    }

    @Test
    @DisplayName("按别人工作流 id 筛选时按查不到处理，不暴露它是否存在")
    void filtersOutWorkflowNotOwned() {
        when(workflowMapper.selectList(any())).thenReturn(List.of(workflow(6001L, "我的工作流")));

        Map<String, Object> data = service.listRuns(USER_ID, "6002", null, 1, 20);

        assertThat(data.get("total")).isEqualTo(0L);
        verify(runMapper, never()).selectPage(any(), any());
    }

    @Test
    @DisplayName("正常分页：字段逐个映射，工作流名从工作流表补")
    void mapsRowFields() {
        WorkflowRunEntity run = run(5001L, 6001L, "success");
        run.setStartedAt(LocalDateTime.of(2026, 11, 5, 23, 11, 32));
        run.setEndedAt(LocalDateTime.of(2026, 11, 5, 23, 11, 33));
        run.setTotalTokens(565);
        run.setTraceId("139c38bb4c2041e8ae6e57b7220915a4");
        stubRunPage(List.of(run), 1L);

        Map<String, Object> data = service.listRuns(USER_ID, null, null, 1, 20);

        assertThat(data.get("total")).isEqualTo(1L);
        assertThat(data.get("page")).isEqualTo(1);
        assertThat(data.get("pageSize")).isEqualTo(20);
        List<?> list = (List<?>) data.get("list");
        assertThat(list).hasSize(1);
        var row = (com.minicoze.server.workflow.vo.WorkflowRunSummaryVO) list.get(0);
        assertThat(row.runId()).isEqualTo(5001L);
        assertThat(row.workflowId()).isEqualTo(6001L);
        assertThat(row.workflowName()).isEqualTo("我的工作流");
        assertThat(row.status()).isEqualTo("success");
        assertThat(row.durationMs()).isEqualTo(1000);
        assertThat(row.totalTokens()).isEqualTo(565);
        assertThat(row.traceId()).isEqualTo("139c38bb4c2041e8ae6e57b7220915a4");
    }

    @Test
    @DisplayName("未结束的运行 durationMs 为 null，不是 0")
    void durationIsNullForRunningRun() {
        WorkflowRunEntity run = run(5002L, 6001L, "running");
        run.setStartedAt(LocalDateTime.of(2026, 11, 5, 23, 11, 32));
        run.setEndedAt(null);
        stubRunPage(List.of(run), 1L);

        var row = (com.minicoze.server.workflow.vo.WorkflowRunSummaryVO)
                ((List<?>) service.listRuns(USER_ID, null, null, 1, 20).get("list")).get(0);

        assertThat(row.durationMs()).isNull();
    }

    @Test
    @DisplayName("status 传了不认识的值直接报参数错误")
    void rejectsUnknownStatus() {
        assertThatThrownBy(() -> service.listRuns(USER_ID, null, "done", 1, 20))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("status 只支持");
        verify(runMapper, never()).selectPage(any(), any());
    }

    @Test
    @DisplayName("workflowId 不是数字时报参数错误，不当作没传")
    void rejectsMalformedWorkflowId() {
        assertThatThrownBy(() -> service.listRuns(USER_ID, "abc", null, 1, 20))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("workflowId 不是合法的数字");
    }

    @Test
    @DisplayName("pageSize 超上限截到 100，page 小于 1 归 1")
    void clampsPagingParams() {
        stubRunPage(List.of(), 0L);

        Map<String, Object> data = service.listRuns(USER_ID, null, null, 0, 500);

        assertThat(data.get("page")).isEqualTo(1);
        assertThat(data.get("pageSize")).isEqualTo(100);
    }

    @Test
    @DisplayName("按状态筛选时 SQL 里带 status 条件；不传时不带")
    void appliesStatusFilterOnlyWhenGiven() {
        stubRunPage(List.of(), 0L);

        service.listRuns(USER_ID, null, "failed", 1, 20);
        String withFilter = captureSqlSegment();

        Mockito.clearInvocations(runMapper);
        stubRunPage(List.of(), 0L);
        service.listRuns(USER_ID, null, null, 1, 20);
        String withoutFilter = captureSqlSegment();

        assertThat(withFilter).contains("status");
        assertThat(withoutFilter).doesNotContain("status");
    }

    @Test
    @DisplayName("未登录（拿不到 userId）直接 40100，不返回空列表")
    void rejectsMissingUser() {
        assertThatThrownBy(() -> service.listRuns(null, null, null, 1, 20))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未认证");
    }

    private String captureSqlSegment() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<WorkflowRunEntity>> captor =
                ArgumentCaptor.forClass((Class<Wrapper<WorkflowRunEntity>>) (Class<?>) Wrapper.class);
        verify(runMapper).selectPage(any(), captor.capture());
        return captor.getValue().getSqlSegment();
    }

    private void stubRunPage(List<WorkflowRunEntity> runs, long total) {
        when(workflowMapper.selectList(any())).thenReturn(List.of(workflow(6001L, "我的工作流")));
        when(workflowMapper.selectBatchIds(any())).thenReturn(List.of(workflow(6001L, "我的工作流")));
        Page<WorkflowRunEntity> page = Page.of(1, 20);
        page.setRecords(runs);
        page.setTotal(total);
        when(runMapper.selectPage(any(), any())).thenReturn(page);
    }

    private WorkflowRunEntity run(Long id, Long workflowId, String status) {
        WorkflowRunEntity run = new WorkflowRunEntity();
        run.setId(id);
        run.setWorkflowId(workflowId);
        run.setStatus(status);
        return run;
    }

    private WorkflowEntity workflow(Long id, String name) {
        WorkflowEntity workflow = new WorkflowEntity();
        workflow.setId(id);
        workflow.setName(name);
        return workflow;
    }
}
