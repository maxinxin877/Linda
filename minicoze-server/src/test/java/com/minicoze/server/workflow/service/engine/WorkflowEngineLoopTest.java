package com.minicoze.server.workflow.service.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 循环节点的引擎级回归测试。
 *
 * <p>为什么必须真跑引擎：循环的关键语义全在「引擎如何驱动循环体」上 ——
 * 每轮换上下文、跨轮共享预算、每轮单独落一条带 iteration 的记录、
 * 循环体不被主流程重复执行。单测任何一个执行器都覆盖不到这些。
 *
 * <p>假执行器只做两件事：把 inputData 原样返回，或按需抛异常。
 * 这样断言输出就能反推出「每轮到底拿到了什么」，不用去猜实现细节。
 */
class WorkflowEngineLoopTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** 记录调用次数、把收到的 inputData 原样返回 */
    private static class EchoExecutor implements NodeExecutor {
        private final String type;
        private final AtomicInteger invocations = new AtomicInteger();
        private final List<String> inputs = new ArrayList<>();

        EchoExecutor(String type) {
            this.type = type;
        }

        @Override
        public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
            invocations.incrementAndGet();
            inputs.add(inputData);
            return inputData;
        }

        @Override
        public String getType() {
            return type;
        }
    }

    /** 指定第几次调用抛异常（从 1 开始），其余正常返回 */
    private static class FailOnNthExecutor implements NodeExecutor {
        private final int failOn;
        private final AtomicInteger invocations = new AtomicInteger();

        FailOnNthExecutor(int failOn) {
            this.failOn = failOn;
        }

        @Override
        public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
            int call = invocations.incrementAndGet();
            if (call == failOn) {
                throw new BusinessException(com.minicoze.server.common.ErrorCode.PARAM_INVALID, "第 " + call + " 轮故意失败");
            }
            return "{\"ok\":true}";
        }

        @Override
        public String getType() {
            return "llm";
        }
    }

    /** 每次调用返回固定 modelCalls，用于验证预算在循环内也扣得上 */
    private static class CountingLlmExecutor implements NodeExecutor {
        private final AtomicInteger invocations = new AtomicInteger();

        @Override
        public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
            invocations.incrementAndGet();
            return "{\"output\":\"x\",\"modelCalls\":1}";
        }

        @Override
        public String getType() {
            return "llm";
        }
    }

    private CanvasGraphDTO.Node node(String id, String type, ObjectNode data) {
        CanvasGraphDTO.Node node = new CanvasGraphDTO.Node();
        node.setId(id);
        node.setType(type);
        node.setData(data == null ? objectMapper.createObjectNode() : data);
        return node;
    }

    private CanvasGraphDTO.Edge edge(String id, String source, String target) {
        CanvasGraphDTO.Edge edge = new CanvasGraphDTO.Edge();
        edge.setId(id);
        edge.setSource(source);
        edge.setTarget(target);
        return edge;
    }

    /**
     * 固定拓扑：n1 start → n2 loop → n5 end，n_body 是循环体（不接主流程连线）。
     * 与真实画布一致：循环体节点只能通过 loop.data.bodyNode 被引用。
     */
    private CanvasGraphDTO loopGraph(ObjectNode loopData, CanvasGraphDTO.Node body) {
        CanvasGraphDTO graph = new CanvasGraphDTO();
        graph.setNodes(List.of(
                node("n1", "start", null),
                node("n2", "loop", loopData),
                body,
                node("n5", "end", null)));
        graph.setEdges(List.of(edge("e1", "n1", "n2"), edge("e2", "n2", "n5")));
        return graph;
    }

    private WorkflowRunNodeMapper mapper() {
        WorkflowRunNodeMapper mapper = mock(WorkflowRunNodeMapper.class);
        when(mapper.insert(any(WorkflowRunNodeEntity.class))).thenReturn(1);
        when(mapper.updateById(any(WorkflowRunNodeEntity.class))).thenReturn(1);
        return mapper;
    }

    @Test
    void 循环体是HTTP节点时受请求次数上限约束() {
        // 循环体放 HTTP 节点 = 一次运行打 N 次外部接口。没有这道闸门，
        // 20 轮循环就是 20 次真实请求，而调用记录里只看得到一次「成功的运行」
        EchoExecutor body = new EchoExecutor("http");
        ObjectNode loopData = objectMapper.createObjectNode();
        loopData.put("mode", "array");
        loopData.put("bodyNode", "n_body");
        loopData.put("items", "[1,2,3]");

        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new EchoExecutor("start"), body, new EchoExecutor("end")));
        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper(), 5000, 10, 2);

        BusinessException error = assertThrows(BusinessException.class, () -> engine.runWorkflow(
                loopGraph(loopData, node("n_body", "http", null)),
                objectMapper.createObjectNode(), "trace", 1L, null));

        assertTrue(error.getMessage().contains("HTTP 请求次数超过上限 (2/2)"), "实际: " + error.getMessage());
        assertEquals(2, body.invocations.get(), "第三次请求必须被拦在最前面，根本不该发出去");
    }

    @Test
    void 主流程HTTP节点也计入请求额度() {
        // 单节点工作流：start → http → end，上限 1 时第一次就放行
        EchoExecutor http = new EchoExecutor("http");
        CanvasGraphDTO graph = new CanvasGraphDTO();
        graph.setNodes(List.of(
                node("n1", "start", null),
                node("n2", "http", null),
                node("n3", "end", null)));
        graph.setEdges(List.of(edge("e1", "n1", "n2"), edge("e2", "n2", "n3")));

        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new EchoExecutor("start"), http, new EchoExecutor("end")));
        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper(), 5000, 10, 1);

        JsonNode result = engine.runWorkflow(graph, objectMapper.createObjectNode(), "trace", 1L, null);

        assertEquals(1, http.invocations.get());
        assertTrue(result != null, "整条链路应该跑完并返回节点输出");
    }

    @Test
    void 数组循环按items逐条执行且每轮写iteration() {
        EchoExecutor body = new EchoExecutor("plugin");
        ObjectNode loopData = objectMapper.createObjectNode();
        loopData.put("mode", "array");
        loopData.put("bodyNode", "n_body");
        loopData.put("items", "[{\"name\":\"甲\"},{\"name\":\"乙\"},{\"name\":\"丙\"}]");

        WorkflowRunNodeMapper mapper = mapper();
        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new EchoExecutor("start"), body, new EchoExecutor("end")));
        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper, 5000, 10);

        JsonNode result = engine.runWorkflow(loopGraph(loopData, node("n_body", "plugin", null)),
                objectMapper.createObjectNode(), "trace", 1L, null);

        assertEquals(3, body.invocations.get(), "三条 item 应该跑三次");
        assertEquals(3, result.get("items").size());
        assertEquals(3, result.get("count").asInt());
        assertEquals(0, result.get("failed").asInt());
        assertTrue(!result.get("truncated").asBoolean());

        // 每轮的上下文里都要带上当前 item 与 1 起的序号
        assertTrue(body.inputs.get(0).contains("甲"), body.inputs.get(0));
        assertTrue(body.inputs.get(2).contains("丙"), body.inputs.get(2));
        assertTrue(body.inputs.get(1).contains("\"_iteration\":2"), body.inputs.get(1));

        ArgumentCaptor<WorkflowRunNodeEntity> captor = ArgumentCaptor.forClass(WorkflowRunNodeEntity.class);
        verify(mapper, atLeastOnce()).insert(captor.capture());
        List<Integer> iterations = captor.getAllValues().stream()
                .filter(row -> "n_body".equals(row.getNodeId()))
                .map(WorkflowRunNodeEntity::getIteration)
                .toList();
        assertEquals(List.of(1, 2, 3), iterations, "循环体每轮一条记录，iteration 从 1 开始递增");
    }

    @Test
    void 超过maxIterations时截断并标记truncated() {
        EchoExecutor body = new EchoExecutor("plugin");
        ObjectNode loopData = objectMapper.createObjectNode();
        loopData.put("mode", "array");
        loopData.put("bodyNode", "n_body");
        loopData.put("items", "[1,2,3,4,5]");
        loopData.put("maxIterations", 2);

        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new EchoExecutor("start"), body, new EchoExecutor("end")));
        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper(), 5000, 10);

        JsonNode result = engine.runWorkflow(loopGraph(loopData, node("n_body", "plugin", null)),
                objectMapper.createObjectNode(), "trace", 1L, null);

        assertEquals(2, body.invocations.get());
        assertEquals(2, result.get("count").asInt());
        assertTrue(result.get("truncated").asBoolean(), "被截断时必须标记，否则用户以为全跑完了");
    }

    @Test
    void count模式按索引迭代且item是数字() {
        EchoExecutor body = new EchoExecutor("assign");
        ObjectNode loopData = objectMapper.createObjectNode();
        loopData.put("mode", "count");
        loopData.put("count", 3);
        loopData.put("bodyNode", "n_body");

        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new EchoExecutor("start"), body, new EchoExecutor("end")));
        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper(), 5000, 10);

        JsonNode result = engine.runWorkflow(loopGraph(loopData, node("n_body", "assign", null)),
                objectMapper.createObjectNode(), "trace", 1L, null);

        assertEquals(3, body.invocations.get());
        assertTrue(body.inputs.get(0).contains("\"value\":0"), body.inputs.get(0));
        assertTrue(body.inputs.get(2).contains("\"value\":2"), body.inputs.get(2));
        assertEquals(3, result.get("count").asInt());
    }

    @Test
    void 单轮失败且onItemError为continue时继续跑完() {
        FailOnNthExecutor body = new FailOnNthExecutor(2);
        ObjectNode loopData = objectMapper.createObjectNode();
        loopData.put("mode", "array");
        loopData.put("bodyNode", "n_body");
        loopData.put("items", "[1,2,3]");
        loopData.put("onItemError", "continue");

        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new EchoExecutor("start"), body, new EchoExecutor("end")));
        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper(), 5000, 10);

        JsonNode result = engine.runWorkflow(loopGraph(loopData, node("n_body", "llm", null)),
                objectMapper.createObjectNode(), "trace", 1L, null);

        assertEquals(3, body.invocations.get(), "continue 语义下三轮都要跑");
        assertEquals(1, result.get("failed").asInt(), "失败轮次必须计数，不能静默吞掉");
    }

    @Test
    void 单轮失败且fails模式立即中断整条运行() {
        FailOnNthExecutor body = new FailOnNthExecutor(2);
        ObjectNode loopData = objectMapper.createObjectNode();
        loopData.put("mode", "array");
        loopData.put("bodyNode", "n_body");
        loopData.put("items", "[1,2,3]");

        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new EchoExecutor("start"), body, new EchoExecutor("end")));
        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper(), 5000, 10);

        BusinessException error = assertThrows(BusinessException.class, () -> engine.runWorkflow(
                loopGraph(loopData, node("n_body", "llm", null)),
                objectMapper.createObjectNode(), "trace", 1L, null));

        assertTrue(error.getMessage().contains("第 2 轮故意失败"), "实际: " + error.getMessage());
        assertEquals(2, body.invocations.get(), "第 3 轮不应该再跑");
    }

    @Test
    void 循环内的模型调用次数也计入总预算() {
        CountingLlmExecutor body = new CountingLlmExecutor();
        ObjectNode loopData = objectMapper.createObjectNode();
        loopData.put("mode", "count");
        loopData.put("count", 5);
        loopData.put("bodyNode", "n_body");

        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new EchoExecutor("start"), body, new EchoExecutor("end")));
        // 上限 2 次：第 3 轮开始前必须被拦下（说明循环体也在扣同一份预算）
        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper(), 5000, 2);

        BusinessException error = assertThrows(BusinessException.class, () -> engine.runWorkflow(
                loopGraph(loopData, node("n_body", "llm", null)),
                objectMapper.createObjectNode(), "trace", 1L, null));

        assertTrue(error.getMessage().contains("模型调用次数超过上限"), "实际: " + error.getMessage());
        assertEquals(2, body.invocations.get());
    }

    @Test
    void 循环体节点不会被主流程重复执行() {
        EchoExecutor body = new EchoExecutor("plugin");
        ObjectNode loopData = objectMapper.createObjectNode();
        loopData.put("mode", "array");
        loopData.put("bodyNode", "n_body");
        loopData.put("items", "[1,2]");

        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new EchoExecutor("start"), body, new EchoExecutor("end")));
        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper(), 5000, 10);

        engine.runWorkflow(loopGraph(loopData, node("n_body", "plugin", null)),
                objectMapper.createObjectNode(), "trace", 1L, null);

        assertEquals(2, body.invocations.get(), "只能由循环驱动 2 次，主流程不许再跑一次");
    }

    @Test
    void 缺少bodyNode时直接报错且不执行任何节点() {
        EchoExecutor body = new EchoExecutor("plugin");
        ObjectNode loopData = objectMapper.createObjectNode();
        loopData.put("mode", "array");
        loopData.put("items", "[1,2]");

        // 循环体这次接在主流程里（n2 → n_body → n5），所以单起点校验会通过，
        // 报错必然来自「循环节点没配 bodyNode」这一条
        CanvasGraphDTO graph = new CanvasGraphDTO();
        graph.setNodes(List.of(
                node("n1", "start", null),
                node("n2", "loop", loopData),
                node("n_body", "plugin", null),
                node("n5", "end", null)));
        graph.setEdges(List.of(edge("e1", "n1", "n2"), edge("e2", "n2", "n_body"), edge("e3", "n_body", "n5")));

        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new EchoExecutor("start"), body, new EchoExecutor("end")));
        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper(), 5000, 10);

        BusinessException error = assertThrows(BusinessException.class, () -> engine.runWorkflow(
                graph, objectMapper.createObjectNode(), "trace", 1L, null));

        assertTrue(error.getMessage().contains("未指定循环体节点"), "实际: " + error.getMessage());
        assertEquals(0, body.invocations.get());
    }

    @Test
    void 循环体没被任何循环引用且孤立时错误里点出节点id() {
        ObjectNode loopData = objectMapper.createObjectNode();
        loopData.put("mode", "array");
        loopData.put("items", "[1,2]");

        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new EchoExecutor("start"), new EchoExecutor("plugin"), new EchoExecutor("end")));
        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper(), 5000, 10);

        BusinessException error = assertThrows(BusinessException.class, () -> engine.runWorkflow(
                loopGraph(loopData, node("n_body", "plugin", null)),
                objectMapper.createObjectNode(), "trace", 1L, null));

        assertTrue(error.getMessage().contains("开始节点"), "实际: " + error.getMessage());
        assertTrue(error.getMessage().contains("n_body"), "错误信息应该点出孤立节点，实际: " + error.getMessage());
    }

    @Test
    void items不是数组时给出可读错误() {
        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new EchoExecutor("start"), new EchoExecutor("plugin"), new EchoExecutor("end")));
        ObjectNode loopData = objectMapper.createObjectNode();
        loopData.put("mode", "array");
        loopData.put("bodyNode", "n_body");
        loopData.put("items", "不是数组");

        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper(), 5000, 10);
        BusinessException error = assertThrows(BusinessException.class, () -> engine.runWorkflow(
                loopGraph(loopData, node("n_body", "plugin", null)),
                objectMapper.createObjectNode(), "trace", 1L, null));

        assertTrue(error.getMessage().contains("items 不是"), "实际: " + error.getMessage());
    }

    @Test
    void 循环体是condition时拒绝执行() {
        NodeExecutorFactory factory = new NodeExecutorFactory(List.of(
                new EchoExecutor("start"), new EchoExecutor("condition"), new EchoExecutor("end")));
        ObjectNode loopData = objectMapper.createObjectNode();
        loopData.put("mode", "count");
        loopData.put("count", 1);
        loopData.put("bodyNode", "n_body");

        WorkflowEngine engine = new WorkflowEngine(factory, objectMapper, mapper(), 5000, 10);
        BusinessException error = assertThrows(BusinessException.class, () -> engine.runWorkflow(
                loopGraph(loopData, node("n_body", "condition", null)),
                objectMapper.createObjectNode(), "trace", 1L, null));

        assertTrue(error.getMessage().contains("循环体不能是 condition 节点"), "实际: " + error.getMessage());
    }
}
