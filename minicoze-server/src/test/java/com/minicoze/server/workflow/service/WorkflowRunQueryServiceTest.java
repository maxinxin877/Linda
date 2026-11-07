package com.minicoze.server.workflow.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import com.minicoze.server.workflow.entity.WorkflowEntity;
import com.minicoze.server.workflow.entity.WorkflowRunEntity;
import com.minicoze.server.workflow.entity.WorkflowRunNodeEntity;
import com.minicoze.server.workflow.mapper.WorkflowMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunNodeMapper;
import com.minicoze.server.workflow.service.impl.WorkflowRunQueryServiceImpl;
import com.minicoze.server.workflow.vo.WorkflowRunVO;

/**
 * 链路钻取：工作流运行明细查询的行为测试。
 *
 * 钉的三件事都是线上真出现过的形态：
 * - workflow_run_node 的 input/output 落库是「JSON 字符串」而不是 jsonb 对象（写入方多序列化了一次），
 *   出参必须解一层，否则前端拿到的是带转义的字符串，用户看到一堆反斜杠；
 * - durationMs 由起止时间现算，运行没结束（endedAt 为空）时必须是 null 而不是 0
 *   —— 0 会在界面上显示成「瞬间完成」，比没数据显示更误导；
 * - 节点必须按 runId 归到各自运行下，跨运行的节点串到一起会让节点耗时全乱。
 */
class WorkflowRunQueryServiceTest {

    private final WorkflowRunMapper runMapper = Mockito.mock(WorkflowRunMapper.class);
    private final WorkflowRunNodeMapper nodeMapper = Mockito.mock(WorkflowRunNodeMapper.class);
    private final WorkflowMapper workflowMapper = Mockito.mock(WorkflowMapper.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final WorkflowRunQueryService service =
            new WorkflowRunQueryServiceImpl(runMapper, nodeMapper, workflowMapper, objectMapper);

    @Test
    @DisplayName("节点上被二次编码的 JSON 字符串要解成对象")
    void unwrapsDoubleEncodedNodeJson() {
        WorkflowRunEntity run = run(5001L, 6001L, "success");
        run.setStartedAt(LocalDateTime.of(2026, 11, 5, 23, 11, 32));
        run.setEndedAt(LocalDateTime.of(2026, 11, 5, 23, 11, 32, 52_000_000));

        WorkflowRunNodeEntity node = node(7001L, 5001L, "n1", "start");
        // 真实库里 json_typeof(input) = string，内容本身是一段 JSON 文本
        node.setInput(new TextNode("{\"input\":\"e2e workflow test\"}"));
        node.setOutput(new TextNode("{\"input\":\"e2e workflow test\"}"));

        when(runMapper.selectList(any())).thenReturn(List.of(run));
        when(nodeMapper.selectList(any())).thenReturn(List.of(node));
        when(workflowMapper.selectBatchIds(any())).thenReturn(List.of(workflow(6001L, "联调工作流")));

        List<WorkflowRunVO> result = service.listByTraceId("139c38bb4c2041e8ae6e57b7220915a4");

        assertThat(result).hasSize(1);
        WorkflowRunVO vo = result.get(0);
        assertThat(vo.workflowName()).isEqualTo("联调工作流");
        assertThat(vo.nodes()).hasSize(1);
        assertThat(vo.nodes().get(0).input().isObject()).isTrue();
        assertThat(vo.nodes().get(0).input().get("input").asText()).isEqualTo("e2e workflow test");
        assertThat(vo.nodes().get(0).output().isObject()).isTrue();
    }

    @Test
    @DisplayName("运行未结束时 durationMs 为 null，不是 0")
    void durationIsNullWhenRunNotFinished() {
        WorkflowRunEntity run = run(5002L, 6002L, "running");
        run.setStartedAt(LocalDateTime.of(2026, 11, 5, 23, 11, 32));
        run.setEndedAt(null);

        when(runMapper.selectList(any())).thenReturn(List.of(run));
        when(nodeMapper.selectList(any())).thenReturn(List.of());
        when(workflowMapper.selectBatchIds(any())).thenReturn(List.of());

        WorkflowRunVO vo = service.listByTraceId("139c38bb4c2041e8ae6e57b7220915a4").get(0);

        assertThat(vo.durationMs()).isNull();
    }

    @Test
    @DisplayName("节点按 runId 归到各自的运行下，不串行")
    void groupsNodesByRun() {
        WorkflowRunEntity runA = run(5003L, 6003L, "success");
        WorkflowRunEntity runB = run(5004L, 6003L, "success");
        runA.setStartedAt(LocalDateTime.of(2026, 11, 5, 23, 11, 32));
        runA.setEndedAt(LocalDateTime.of(2026, 11, 5, 23, 11, 33));
        runB.setStartedAt(LocalDateTime.of(2026, 11, 5, 23, 12, 0));
        runB.setEndedAt(LocalDateTime.of(2026, 11, 5, 23, 12, 2));

        WorkflowRunNodeEntity nodeA1 = node(7002L, 5003L, "n1", "start");
        WorkflowRunNodeEntity nodeA2 = node(7003L, 5003L, "n2", "end");
        WorkflowRunNodeEntity nodeB1 = node(7004L, 5004L, "n1", "start");

        when(runMapper.selectList(any())).thenReturn(List.of(runA, runB));
        when(nodeMapper.selectList(any())).thenReturn(List.of(nodeA1, nodeA2, nodeB1));
        when(workflowMapper.selectBatchIds(any())).thenReturn(List.of(workflow(6003L, "联调工作流")));

        List<WorkflowRunVO> result = service.listByTraceId("139c38bb4c2041e8ae6e57b7220915a4");

        assertThat(result).hasSize(2);
        assertThat(result.get(0).nodes()).hasSize(2);
        assertThat(result.get(1).nodes()).hasSize(1);
        assertThat(result.get(0).durationMs()).isEqualTo(1000);
        assertThat(result.get(1).durationMs()).isEqualTo(2000);
    }

    private WorkflowRunEntity run(Long id, Long workflowId, String status) {
        WorkflowRunEntity run = new WorkflowRunEntity();
        run.setId(id);
        run.setWorkflowId(workflowId);
        run.setTraceId("139c38bb4c2041e8ae6e57b7220915a4");
        run.setStatus(status);
        return run;
    }

    private WorkflowRunNodeEntity node(Long id, Long runId, String nodeId, String nodeType) {
        WorkflowRunNodeEntity node = new WorkflowRunNodeEntity();
        node.setId(id);
        node.setRunId(runId);
        node.setNodeId(nodeId);
        node.setNodeType(nodeType);
        node.setStatus("success");
        node.setDurationMs(1);
        return node;
    }

    private WorkflowEntity workflow(Long id, String name) {
        WorkflowEntity workflow = new WorkflowEntity();
        workflow.setId(id);
        workflow.setName(name);
        return workflow;
    }
}