package com.minicoze.server.workflow.service.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.entity.WorkflowRunNodeEntity;
import com.minicoze.server.workflow.mapper.WorkflowRunNodeMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 中止运行的引擎侧回归测试。
 *
 * 为什么必须真跑引擎：中止的兑现点在「回到 while 开头」这一刻，
 * 只测 assertNotCancelled 无法证明「正在跑的那个节点跑完、下一个节点不再开始」。
 *
 * 为什么断言「被拦的节点没有 running 行」：中止是用户看到的操作，
 * 记录里多一条只有 started_at 的 run_node 会让人误以为「还有个节点在跑」。
 */
class WorkflowRunCancelTest {

    private static final long RUN_ID = 9001L;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** start 执行完就登记中止，用来模拟「用户在第一个节点跑着时点了中止」 */
    private static class CancelAfterRunExecutor implements NodeExecutor {
        private final WorkflowRunCancellationRegistry registry;
        private final List<String> executed = new ArrayList<>();

        CancelAfterRunExecutor(WorkflowRunCancellationRegistry registry) {
            this.registry = registry;
        }

        @Override
        public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
            executed.add(node.getId());
            registry.request(RUN_ID);
            return "{\"output\":\"done\"}";
        }

        @Override
        public String getType() {
            return "start";
        }
    }

    private static class PassThroughExecutor implements NodeExecutor {
        private final String type;

        PassThroughExecutor(String type) {
            this.type = type;
        }

        @Override
        public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
            return "{\"output\":\"done\"}";
        }

        @Override
        public String getType() {
            return type;
        }
    }

    private CanvasGraphDTO graph(String... nodeTypes) {
        List<CanvasGraphDTO.Node> nodes = new ArrayList<>();
        List<CanvasGraphDTO.Edge> edges = new ArrayList<>();
        for (int i = 0; i < nodeTypes.length; i++) {
            CanvasGraphDTO.Node node = new CanvasGraphDTO.Node();
            node.setId("n" + (i + 1));
            node.setType(nodeTypes[i]);
            node.setData(objectMapper.createObjectNode());
            nodes.add(node);
            if (i > 0) {
                CanvasGraphDTO.Edge edge = new CanvasGraphDTO.Edge();
                edge.setId("e" + i);
                edge.setSource("n" + i);
                edge.setTarget("n" + (i + 1));
                edges.add(edge);
            }
        }
        CanvasGraphDTO graph = new CanvasGraphDTO();
        graph.setNodes(nodes);
        graph.setEdges(edges);
        return graph;
    }

    private WorkflowRunNodeMapper mapper() {
        WorkflowRunNodeMapper mapper = mock(WorkflowRunNodeMapper.class);
        when(mapper.insert(any(WorkflowRunNodeEntity.class))).thenReturn(1);
        when(mapper.updateById(any(WorkflowRunNodeEntity.class))).thenReturn(1);
        return mapper;
    }

    @Test
    void 登记中止后下一个节点不再执行且抛可读错误() {
        WorkflowRunCancellationRegistry registry = new WorkflowRunCancellationRegistry();
        CancelAfterRunExecutor start = new CancelAfterRunExecutor(registry);
        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(start, new PassThroughExecutor("llm")));
        WorkflowRunNodeMapper mapper = mapper();
        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper, 60000, 10, 10, registry);

        BusinessException error = assertThrows(BusinessException.class,
                () -> engine.runWorkflow(graph("start", "llm", "end"), objectMapper.createObjectNode(),
                        "trace-cancel", RUN_ID, null));

        assertTrue(error.getMessage().contains("运行已被用户中止"), "实际: " + error.getMessage());
        assertTrue(error.getMessage().contains("n1"), "应说明跑到哪个节点: " + error.getMessage());
        assertEquals(List.of("n1"), start.executed, "start 之后不该再执行任何节点");

        // 只应有 n1 一条已落库的 running 行；后续节点连 running 行都不该出现
        ArgumentCaptor<WorkflowRunNodeEntity> captor = ArgumentCaptor.forClass(WorkflowRunNodeEntity.class);
        org.mockito.Mockito.verify(mapper, org.mockito.Mockito.times(1)).insert(captor.capture());
        assertEquals("n1", captor.getValue().getNodeId());
    }

    @Test
    void 登记被消费后同一进程内不再误命中() {
        WorkflowRunCancellationRegistry registry = new WorkflowRunCancellationRegistry();
        registry.request(RUN_ID);
        assertTrue(registry.isRequested(RUN_ID));
        registry.clear(RUN_ID);
        assertEquals(false, registry.isRequested(RUN_ID));
    }

    @Test
    void 没有中止请求时正常跑完() {
        WorkflowRunCancellationRegistry registry = new WorkflowRunCancellationRegistry();
        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new PassThroughExecutor("start"), new PassThroughExecutor("llm"),
                new PassThroughExecutor("end")));
        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper(), 60000, 10, 10, registry);

        var result = engine.runWorkflow(graph("start", "llm", "end"), objectMapper.createObjectNode(),
                "trace-ok", RUN_ID, null);

        assertEquals("done", result.path("output").asText());
    }
}
