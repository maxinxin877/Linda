package com.minicoze.server.workflow.service.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.common.ErrorCode;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 节点级重试的引擎侧回归测试。
 *
 * 为什么必须真跑引擎：重试的判定点在「执行器抛出瞬时异常、而节点还没落终态」这一刻。
 * 只测 maxRetriesOf 无法证明「重试后节点记成 success、不重试的异常一次就冒泡」。
 *
 * 为什么强调「配置类错误不重试」：LLM 没配模型 ID 这种错误重试两次 = 多两次请求，
 * 还是同样的报错，用户只会觉得系统卡了 400ms。
 */
class WorkflowNodeRetryTest {

    private static final long RUN_ID = 7001L;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 前 transientTimes 次调用抛瞬时异常，之后成功。
     *
     * 用计数器而不是「第一次必失败」的桩：这样才能验证「重试上限是 2」这类边界 ——
     * 一直失败的执行器配上上限 2，应该被调用 3 次（首发 + 2 次重试）。
     */
    private static class FlakyExecutor implements NodeExecutor {
        private final String type;
        private final int transientTimes;
        private final RuntimeException fatal;
        private final List<String> calls = new ArrayList<>();

        FlakyExecutor(String type, int transientTimes) {
            this(type, transientTimes, null);
        }

        FlakyExecutor(String type, int transientTimes, RuntimeException fatal) {
            this.type = type;
            this.transientTimes = transientTimes;
            this.fatal = fatal;
        }

        @Override
        public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
            calls.add(node.getId());
            if (fatal != null) {
                throw fatal;
            }
            if (calls.size() <= transientTimes) {
                throw new TransientNodeFailureException("上游连接被重置");
            }
            return "{\"output\":\"ok\"}";
        }

        @Override
        public String getType() {
            return type;
        }
    }

    private CanvasGraphDTO graph(int maxRetries, String... nodeTypes) {
        List<CanvasGraphDTO.Node> nodes = new ArrayList<>();
        List<CanvasGraphDTO.Edge> edges = new ArrayList<>();
        for (int i = 0; i < nodeTypes.length; i++) {
            CanvasGraphDTO.Node node = new CanvasGraphDTO.Node();
            node.setId("n" + (i + 1));
            node.setType(nodeTypes[i]);
            ObjectNode data = objectMapper.createObjectNode();
            data.put("maxRetries", maxRetries);
            node.setData(data);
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

    private NodeExecutor startExecutor() {
        return new NodeExecutor() {
            @Override
            public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
                return "{\"output\":\"started\"}";
            }

            @Override
            public String getType() {
                return "start";
            }
        };
    }

    private WorkflowRunNodeMapper mapper() {
        WorkflowRunNodeMapper mapper = mock(WorkflowRunNodeMapper.class);
        when(mapper.insert(any(WorkflowRunNodeEntity.class))).thenReturn(1);
        when(mapper.updateById(any(WorkflowRunNodeEntity.class))).thenReturn(1);
        return mapper;
    }

    private NodeExecutor passThrough(String type) {
        return new NodeExecutor() {
            @Override
            public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
                return "{\"output\":\"ok\"}";
            }

            @Override
            public String getType() {
                return type;
            }
        };
    }

    private WorkflowEngine engine(NodeExecutor... executors) {
        List<NodeExecutor> all = new ArrayList<>();
        all.add(startExecutor());
        all.add(passThrough("end"));
        all.addAll(List.of(executors));
        return new WorkflowEngine(new NodeExecutorFactory(all), objectMapper, mapper(), 60000, 10);
    }

    @Test
    void 瞬时失败一次后重试成功且节点记为success() {
        FlakyExecutor llm = new FlakyExecutor("llm", 1);
        WorkflowEngine engine = engine(llm);

        var result = engine.runWorkflow(graph(2, "start", "llm", "end"), objectMapper.createObjectNode(),
                "trace-retry-ok", RUN_ID, null);

        assertEquals(2, llm.calls.size(), "失败一次 + 重试一次，共两次调用");
        assertEquals("ok", result.path("output").asText());
    }

    @Test
    void 配置类错误不重试只调用一次() {
        FlakyExecutor llm = new FlakyExecutor("llm", 0,
                new BusinessException(ErrorCode.PARAM_INVALID, "LLM节点未配置模型ID (modelConfigId)"));
        WorkflowEngine engine = engine(llm);

        BusinessException error = assertThrows(BusinessException.class,
                () -> engine.runWorkflow(graph(2, "start", "llm", "end"), objectMapper.createObjectNode(),
                        "trace-retry-config", RUN_ID, null));

        assertTrue(error.getMessage().contains("未配置模型ID"), "实际: " + error.getMessage());
        assertEquals(1, llm.calls.size(), "配置错误重试也不会好，必须只调一次");
    }

    @Test
    void 未配置maxRetries时保持不重试() {
        FlakyExecutor llm = new FlakyExecutor("llm", 1);
        WorkflowEngine engine = engine(llm);

        BusinessException error = assertThrows(BusinessException.class,
                () -> engine.runWorkflow(graph(0, "start", "llm", "end"), objectMapper.createObjectNode(),
                        "trace-retry-off", RUN_ID, null));

        assertTrue(error.getMessage().contains("连接被重置"), "实际: " + error.getMessage());
        assertEquals(1, llm.calls.size(), "老画布没有该字段，行为必须和以前一样");
    }

    @Test
    void 重试次数被硬上限钳到两次() {
        FlakyExecutor llm = new FlakyExecutor("llm", 10);
        WorkflowEngine engine = engine(llm);

        BusinessException error = assertThrows(BusinessException.class,
                () -> engine.runWorkflow(graph(5, "start", "llm", "end"), objectMapper.createObjectNode(),
                        "trace-retry-cap", RUN_ID, null));

        assertTrue(error.getMessage().contains("连接被重置"), "实际: " + error.getMessage());
        assertEquals(3, llm.calls.size(), "首发 + 最多 2 次重试，配 5 也只能跑 3 次");
    }

    @Test
    void 不可重试的节点类型即使配了maxRetries也不重试() {
        // assign 是纯本地计算，失败一定是配置问题；让它重试只会把同一个错误再算一遍
        FlakyExecutor assign = new FlakyExecutor("assign", 1);
        WorkflowEngine engine = engine(assign);

        assertThrows(BusinessException.class,
                () -> engine.runWorkflow(graph(2, "start", "assign", "end"), objectMapper.createObjectNode(),
                        "trace-retry-type", RUN_ID, null));

        assertEquals(1, assign.calls.size());
    }

    @Test
    void 重试成功后节点行不会留下失败痕迹() {
        FlakyExecutor llm = new FlakyExecutor("llm", 1);
        WorkflowRunNodeMapper mapper = mapper();
        NodeExecutorFactory factory = new NodeExecutorFactory(
                List.of(startExecutor(), llm, passThrough("end")));
        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper, 60000, 10);

        engine.runWorkflow(graph(2, "start", "llm", "end"), objectMapper.createObjectNode(),
                "trace-retry-rows", RUN_ID, null);

        ArgumentCaptor<WorkflowRunNodeEntity> captor = ArgumentCaptor.forClass(WorkflowRunNodeEntity.class);
        verify(mapper, times(3)).insert(captor.capture());
        List<String> inserted = captor.getAllValues().stream().map(WorkflowRunNodeEntity::getNodeId).toList();
        assertEquals(List.of("n1", "n2", "n3"), inserted, "重试不应多插 running 行");

        ArgumentCaptor<WorkflowRunNodeEntity> updated = ArgumentCaptor.forClass(WorkflowRunNodeEntity.class);
        verify(mapper, times(3)).updateById(updated.capture());
        for (WorkflowRunNodeEntity row : updated.getAllValues()) {
            assertEquals("success", row.getStatus(), "重试成功后不该有 failed 行");
        }
    }
}
