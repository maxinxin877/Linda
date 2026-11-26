package com.minicoze.server.workflow.service.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.entity.WorkflowRunNodeEntity;
import com.minicoze.server.workflow.mapper.WorkflowRunNodeMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 单节点超时的引擎侧回归测试。
 *
 * 为什么要真跑：超时的兑现点是「换线程执行 + get(timeout) 抛 TimeoutException」这条路径，
 * 只测 nodeTimeoutOf 的钳位无法证明「慢节点真的被打断、快节点不受影响」。
 *
 * 为什么断言耗时：如果实现变成「跑完再判是否超时」，用户等的是 800ms 却看到一句
 * 「超时（150ms）」，那就是骗人的 —— 这里用宽松上限把这种实现钉死。
 */
class WorkflowNodeTimeoutTest {

    private static final long RUN_ID = 6001L;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** 固定睡 ms 毫秒再返回；calls 用来验证重试次数 */
    private static class SlowExecutor implements NodeExecutor {
        private final String type;
        private final long sleepMs;
        private final RuntimeException fatal;
        private final List<String> calls = new ArrayList<>();

        SlowExecutor(String type, long sleepMs) {
            this(type, sleepMs, null);
        }

        SlowExecutor(String type, long sleepMs, RuntimeException fatal) {
            this.type = type;
            this.sleepMs = sleepMs;
            this.fatal = fatal;
        }

        @Override
        public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
            calls.add(node.getId());
            if (fatal != null) {
                throw fatal;
            }
            try {
                Thread.sleep(sleepMs);
            } catch (InterruptedException e) {
                // 被超时打断是预期路径：恢复标记后如实返回，让测试能看出「真的被中断了」
                Thread.currentThread().interrupt();
            }
            return "{\"output\":\"slow\"}";
        }

        @Override
        public String getType() {
            return type;
        }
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

    private CanvasGraphDTO graph(long nodeTimeoutMs, int maxRetries, String... nodeTypes) {
        List<CanvasGraphDTO.Node> nodes = new ArrayList<>();
        List<CanvasGraphDTO.Edge> edges = new ArrayList<>();
        for (int i = 0; i < nodeTypes.length; i++) {
            CanvasGraphDTO.Node node = new CanvasGraphDTO.Node();
            node.setId("n" + (i + 1));
            node.setType(nodeTypes[i]);
            ObjectNode data = objectMapper.createObjectNode();
            if (nodeTimeoutMs > 0) {
                data.put("timeoutMs", nodeTimeoutMs);
            }
            if (maxRetries > 0) {
                data.put("maxRetries", maxRetries);
            }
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

    private WorkflowRunNodeMapper mapper() {
        WorkflowRunNodeMapper mapper = mock(WorkflowRunNodeMapper.class);
        when(mapper.insert(any(WorkflowRunNodeEntity.class))).thenReturn(1);
        when(mapper.updateById(any(WorkflowRunNodeEntity.class))).thenReturn(1);
        return mapper;
    }

    private WorkflowEngine engine(NodeExecutor... executors) {
        List<NodeExecutor> all = new ArrayList<>();
        all.add(passThrough("start"));
        all.add(passThrough("end"));
        all.addAll(List.of(executors));
        return new WorkflowEngine(new NodeExecutorFactory(all), objectMapper, mapper(), 60000, 10);
    }

    @Test
    void 慢节点被节点级超时打断() {
        SlowExecutor llm = new SlowExecutor("llm", 800);
        WorkflowEngine engine = engine(llm);

        long start = System.currentTimeMillis();
        BusinessException error = assertThrows(BusinessException.class,
                () -> engine.runWorkflow(graph(150, 0, "start", "llm", "end"),
                        objectMapper.createObjectNode(), "trace-timeout", RUN_ID, null));
        long cost = System.currentTimeMillis() - start;

        assertTrue(error.getMessage().contains("节点执行超时（150ms）"), "实际: " + error.getMessage());
        assertTrue(cost < 700, "应当在超时点就返回，实测 " + cost + "ms");
    }

    @Test
    void 未配置节点超时时慢节点照常跑完() {
        SlowExecutor llm = new SlowExecutor("llm", 400);
        WorkflowEngine engine = engine(llm);

        var result = engine.runWorkflow(graph(0, 0, "start", "llm"),
                objectMapper.createObjectNode(), "trace-no-timeout", RUN_ID, null);

        assertEquals("slow", result.path("output").asText());
    }

    @Test
    void 快节点配置了超时也不受影响() {
        SlowExecutor llm = new SlowExecutor("llm", 10);
        WorkflowEngine engine = engine(llm);

        var result = engine.runWorkflow(graph(1000, 0, "start", "llm"),
                objectMapper.createObjectNode(), "trace-fast", RUN_ID, null);

        assertEquals("slow", result.path("output").asText());
    }

    @Test
    void 超时算瞬时故障可以重试() {
        SlowExecutor llm = new SlowExecutor("llm", 800);
        WorkflowEngine engine = engine(llm);

        assertThrows(BusinessException.class,
                () -> engine.runWorkflow(graph(150, 1, "start", "llm", "end"),
                        objectMapper.createObjectNode(), "trace-timeout-retry", RUN_ID, null));

        assertEquals(2, llm.calls.size(), "超时被标成瞬时故障，maxRetries=1 应当再试一次");
    }

    @Test
    void 执行器抛出的业务异常原样透出不包成执行异常() {
        SlowExecutor llm = new SlowExecutor("llm", 0,
                new BusinessException(ErrorCode.PARAM_INVALID, "LLM节点未配置模型ID (modelConfigId)"));
        WorkflowEngine engine = engine(llm);

        BusinessException error = assertThrows(BusinessException.class,
                () -> engine.runWorkflow(graph(1000, 0, "start", "llm", "end"),
                        objectMapper.createObjectNode(), "trace-passthrough", RUN_ID, null));

        assertTrue(error.getMessage().contains("未配置模型ID"), "实际: " + error.getMessage());
        assertEquals(1, llm.calls.size());
    }
}
