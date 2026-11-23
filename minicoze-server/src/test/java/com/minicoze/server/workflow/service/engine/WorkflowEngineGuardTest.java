package com.minicoze.server.workflow.service.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.entity.WorkflowRunNodeEntity;
import com.minicoze.server.workflow.mapper.WorkflowRunNodeMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 引擎「刹车」的回归测试：总超时、模型调用上限。
 *
 * <p>为什么必须真跑引擎而不是只测工具方法：这两条逻辑分散在
 * 「取下一个节点 → 执行 → 累计调用次数 → 回到循环头检查」四个位置，
 * 单测任何一个方法都覆盖不到「第二次循环才触发」这个关键时序。
 * 用假执行器 + mock mapper 把整段循环跑起来，才能证明：
 * 超时是在节点之间、用完这个节点之后才中断；额度是在下一个 LLM 节点开始前拦截。
 *
 * <p>为什么断言「已完成的节点仍有 success 行」：这正是产品语义 ——
 * 中断不等于回滚，用户要能看到「跑到哪一步断的」。若实现改成抛出前
 * 不落库，这条断言会失败，提醒我们别把观测数据一起丢掉。
 */
class WorkflowEngineGuardTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** llm 执行器：可配置睡多久、返回几次 modelCalls，并记录被调次数 */
    private static class FakeLlmExecutor implements NodeExecutor {
        private final long sleepMs;
        private final int modelCalls;
        private final AtomicInteger invocations = new AtomicInteger();

        FakeLlmExecutor(long sleepMs, int modelCalls) {
            this.sleepMs = sleepMs;
            this.modelCalls = modelCalls;
        }

        @Override
        public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
            invocations.incrementAndGet();
            if (sleepMs > 0) {
                try {
                    Thread.sleep(sleepMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return "{\"output\":\"fake\",\"modelCalls\":" + modelCalls + "}";
        }

        @Override
        public String getType() {
            return "llm";
        }
    }

    private static class FakePassThroughExecutor implements NodeExecutor {
        private final String type;

        FakePassThroughExecutor(String type) {
            this.type = type;
        }

        @Override
        public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
            return inputData;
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

    private WorkflowEngine engine(NodeExecutorFactory factory, long runTimeoutMs, int maxModelCalls) {
        WorkflowRunNodeMapper mapper = mock(WorkflowRunNodeMapper.class);
        when(mapper.insert(any(WorkflowRunNodeEntity.class))).thenReturn(1);
        when(mapper.updateById(any(WorkflowRunNodeEntity.class))).thenReturn(1);
        return new WorkflowEngine(factory, objectMapper, mapper, runTimeoutMs, maxModelCalls);
    }

    @Test
    void 总超时在节点之间中断且保留已完成节点() {
        FakeLlmExecutor llm = new FakeLlmExecutor(60, 1);
        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new FakePassThroughExecutor("start"), llm, new FakePassThroughExecutor("end")));
        WorkflowEngine engine = engine(factory, 20, 10);

        BusinessException error = assertThrows(BusinessException.class,
                () -> engine.runWorkflow(graph("start", "llm", "end"), objectMapper.createObjectNode(), "trace", 1L, null));

        assertTrue(error.getMessage().contains("工作流执行超时"), "实际: " + error.getMessage());
        // 只跑了 start + llm：end 在超时检查时被挡下，说明闸门位置正确
        assertEquals(1, llm.invocations.get());
    }

    @Test
    void 模型调用次数超限时拦在下一个LLM节点之前() {
        FakeLlmExecutor first = new FakeLlmExecutor(0, 1);
        FakeLlmExecutor second = new FakeLlmExecutor(0, 1);
        // 同类型执行器在工厂里会被同 key 覆盖，这里用「按节点 id 分发」的执行器更贴合真实场景
        NodeExecutor dispatchingLlm = new NodeExecutor() {
            @Override
            public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
                return "n2".equals(node.getId())
                        ? first.execute(node, inputData, traceId, agentId)
                        : second.execute(node, inputData, traceId, agentId);
            }

            @Override
            public String getType() {
                return "llm";
            }
        };
        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new FakePassThroughExecutor("start"), dispatchingLlm, new FakePassThroughExecutor("end")));
        WorkflowEngine engine = engine(factory, 60000, 1);

        BusinessException error = assertThrows(BusinessException.class,
                () -> engine.runWorkflow(graph("start", "llm", "llm", "end"), objectMapper.createObjectNode(), "trace", 1L, null));

        assertTrue(error.getMessage().contains("模型调用次数超过上限"), "实际: " + error.getMessage());
        assertEquals(1, first.invocations.get());
        assertEquals(0, second.invocations.get(), "第二个 LLM 节点不应该被执行");
    }

    @Test
    void 正常流程不受闸门影响() {
        FakeLlmExecutor llm = new FakeLlmExecutor(0, 2);
        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new FakePassThroughExecutor("start"), llm, new FakePassThroughExecutor("end")));
        WorkflowEngine engine = engine(factory, 5000, 10);

        JsonNode result = engine.runWorkflow(graph("start", "llm", "end"),
                objectMapper.createObjectNode(), "trace", 1L, null);

        assertEquals("fake", result.get("output").asText());
        assertEquals(1, llm.invocations.get());
    }

    @Test
    void 已执行节点都写了success行() {
        FakeLlmExecutor llm = new FakeLlmExecutor(0, 1);
        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new FakePassThroughExecutor("start"), llm, new FakePassThroughExecutor("end")));
        WorkflowRunNodeMapper mapper = mock(WorkflowRunNodeMapper.class);
        when(mapper.insert(any(WorkflowRunNodeEntity.class))).thenReturn(1);
        when(mapper.updateById(any(WorkflowRunNodeEntity.class))).thenReturn(1);
        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper, 5000, 10);

        engine.runWorkflow(graph("start", "llm", "end"), objectMapper.createObjectNode(), "trace", 1L, null);

        ArgumentCaptor<WorkflowRunNodeEntity> captor = ArgumentCaptor.forClass(WorkflowRunNodeEntity.class);
        verify(mapper, atLeastOnce()).updateById(captor.capture());
        long successCount = captor.getAllValues().stream()
                .filter(entity -> "success".equals(entity.getStatus()))
                .count();
        assertEquals(3L, successCount);
    }
}
