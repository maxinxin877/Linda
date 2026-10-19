package com.minicoze.server.workflow.service.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.BizException;
import com.minicoze.server.common.DagParser;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.entity.WorkflowRunEntity;
import com.minicoze.server.workflow.entity.WorkflowRunNodeEntity;
import com.minicoze.server.workflow.mapper.WorkflowRunMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunNodeMapper;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class WorkflowEngine {

    private final NodeExecutorFactory executorFactory;
    private final ObjectMapper objectMapper;
    private final WorkflowRunMapper runMapper;
    private final WorkflowRunNodeMapper nodeMapper;

    public WorkflowEngine(NodeExecutorFactory executorFactory,
                          ObjectMapper objectMapper,
                          WorkflowRunMapper runMapper,
                          WorkflowRunNodeMapper nodeMapper) {
        this.executorFactory = executorFactory;
        this.objectMapper = objectMapper;
        this.runMapper = runMapper;
        this.nodeMapper = nodeMapper;
    }

    public String runWorkflow(Long workflowId, CanvasGraphDTO graph, JsonNode initialInput, String traceId, String toolCallId) {
        // 1. 拿到拓扑排序好的执行顺序
        List<String> executionOrder = DagParser.getExecutionOrder(graph);

        // 2. 创建并写入 workflow_run 主流水 (状态 running)
        WorkflowRunEntity run = new WorkflowRunEntity();
        run.setWorkflowId(workflowId);
        run.setTraceId(traceId);
        run.setToolCallId(toolCallId);
        run.setInput(initialInput != null ? initialInput.toString() : "{}");
        run.setStatus("running");
        run.setStartedAt(LocalDateTime.now());
        runMapper.insert(run); // 落库

        Map<String, String> context = new HashMap<>();
        String currentInput = initialInput != null ? initialInput.toString() : "{}";

        System.out.println("========== 工作流开始执行 ==========");
        System.out.println("执行顺序: " + executionOrder);

        try {
            // 3. 按顺序遍历执行
            for (String nodeId : executionOrder) {
                CanvasGraphDTO.Node currentNode = findNodeById(graph, nodeId);
                NodeExecutor executor = executorFactory.getExecutor(currentNode.getType());

                System.out.println("正在执行节点: [" + currentNode.getType() + "] " + nodeId);

                // 3.1 创建节点流水 (状态 running)
                WorkflowRunNodeEntity nodeRun = new WorkflowRunNodeEntity();
                nodeRun.setRunId(run.getId());
                nodeRun.setNodeId(nodeId);
                nodeRun.setNodeType(currentNode.getType());
                nodeRun.setInput(currentInput);
                nodeRun.setStatus("running");
                nodeRun.setStartedAt(LocalDateTime.now());
                nodeMapper.insert(nodeRun);

                long startTime = System.currentTimeMillis();
                String output = executor.execute(currentNode, currentInput, traceId);
                long duration = System.currentTimeMillis() - startTime;

                // 3.2 更新节点流水 (状态 success)
                nodeRun.setOutput(output);
                nodeRun.setStatus("success");
                nodeRun.setDurationMs((int) duration);
                nodeRun.setEndedAt(LocalDateTime.now());
                nodeMapper.updateById(nodeRun);

                context.put(nodeId, output);
                currentInput = output;
            }

            // 4. 更新主流水 (状态 success)
            run.setStatus("success");
            run.setOutput(currentInput);
            run.setEndedAt(LocalDateTime.now());
            runMapper.updateById(run);

            System.out.println("========== 工作流执行完毕 ==========");
            return currentInput;

        } catch (Exception e) {
            // 5. 如果中途异常，更新主流水为 failed
            run.setStatus("failed");
            run.setErrorMessage(e.getMessage());
            run.setEndedAt(LocalDateTime.now());
            runMapper.updateById(run);

            throw new BizException(50000, "工作流执行失败: " + e.getMessage());
        }
    }

    private CanvasGraphDTO.Node findNodeById(CanvasGraphDTO graph, String id) {
        return graph.getNodes().stream()
                .filter(n -> n.getId().equals(id))
                .findFirst()
                .orElseThrow(() -> new BizException(40400, "节点不存在: " + id));
    }
}