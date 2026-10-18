package com.minicoze.server.workflow.service.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.BizException;
import com.minicoze.server.common.DagParser;
import com.minicoze.server.dto.CanvasGraphDTO;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class WorkflowEngine {

    private final NodeExecutorFactory executorFactory;
    private final ObjectMapper objectMapper;

    public WorkflowEngine(NodeExecutorFactory executorFactory, ObjectMapper objectMapper) {
        this.executorFactory = executorFactory;
        this.objectMapper = objectMapper;
    }

    public String runWorkflow(CanvasGraphDTO graph, JsonNode initialInput) {
        List<String> executionOrder = DagParser.getExecutionOrder(graph);
        Map<String, String> context = new HashMap<>();
        String currentInput = initialInput != null ? initialInput.toString() : "{}";

        System.out.println("========== 工作流开始执行 ==========");
        System.out.println("执行顺序: " + executionOrder);

        for (String nodeId : executionOrder) {
            CanvasGraphDTO.Node currentNode = findNodeById(graph, nodeId);
            NodeExecutor executor = executorFactory.getExecutor(currentNode.getType());

            System.out.println("正在执行节点: [" + currentNode.getType() + "] " + nodeId);
            String output = executor.execute(currentNode, currentInput);

            context.put(nodeId, output);
            currentInput = output;
        }

        System.out.println("========== 工作流执行完毕 ==========");
        return currentInput;
    }

    private CanvasGraphDTO.Node findNodeById(CanvasGraphDTO graph, String id) {
        return graph.getNodes().stream()
                .filter(n -> n.getId().equals(id))
                .findFirst()
                .orElseThrow(() -> new BizException(40400, "节点不存在: " + id));
    }
}