package com.minicoze.server.workflow.service.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.BizException;
import com.minicoze.server.common.DagParser;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.entity.WorkflowRunNodeEntity;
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
    private final WorkflowRunNodeMapper nodeMapper;

    public WorkflowEngine(NodeExecutorFactory executorFactory,
                          ObjectMapper objectMapper,
                          WorkflowRunNodeMapper nodeMapper) {
        this.executorFactory = executorFactory;
        this.objectMapper = objectMapper;
        this.nodeMapper = nodeMapper;
    }

    public String runWorkflow(CanvasGraphDTO graph, JsonNode initialInput, String traceId, Long runId) {
        // 1. 拿到拓扑排序好的执行顺序
        List<String> executionOrder = DagParser.getExecutionOrder(graph);

        // 2. 准备变量上下文
        Map<String, String> context = new HashMap<>();
        String currentInput = initialInput != null ? initialInput.toString() : "{}";

        // 🌟 核心修复：把用户的初始入参死死钉在上下文里（对应 start 节点）
        if (!executionOrder.isEmpty()) {
            String startNodeId = executionOrder.get(0);
            context.put(startNodeId, currentInput);
        }

        System.out.println("========== 工作流开始执行 ==========");
        System.out.println("执行顺序: " + executionOrder);

        // 3. 按顺序遍历执行
        for (String nodeId : executionOrder) {
            CanvasGraphDTO.Node currentNode = findNodeById(graph, nodeId);
            NodeExecutor executor = executorFactory.getExecutor(currentNode.getType());

            System.out.println("正在执行节点: [" + currentNode.getType() + "] " + nodeId);

            // ================= 记录节点执行前状态 (running) =================
            WorkflowRunNodeEntity nodeEntity = new WorkflowRunNodeEntity();
            nodeEntity.setRunId(runId);
            nodeEntity.setNodeId(nodeId);
            nodeEntity.setNodeType(currentNode.getType());
            nodeEntity.setInput(currentInput);
            nodeEntity.setStatus("running");
            nodeEntity.setStartedAt(LocalDateTime.now());
            nodeMapper.insert(nodeEntity);

            long startTime = System.currentTimeMillis();

            try {
                // ================= 🌟 核心魔法：变量替换 =================
                if (currentNode.getData() != null) {
                    String nodeDataStr = currentNode.getData().toString();
                    // 此时 context 里已经稳稳地存着 {"city":"北京"} 了
                    String resolvedDataStr = VariableResolver.resolve(nodeDataStr, context);
                    try {
                        currentNode.setData(objectMapper.readTree(resolvedDataStr));
                    } catch (Exception e) {
                        throw new BizException(50000, "节点变量解析失败");
                    }
                }

                // ================= 执行真实的节点逻辑 =================
                String output = executor.execute(currentNode, currentInput, traceId);

                // ================= 更新节点状态为 success =================
                nodeEntity.setOutput(output);
                nodeEntity.setStatus("success");
                nodeEntity.setDurationMs((int)(System.currentTimeMillis() - startTime));
                nodeEntity.setEndedAt(LocalDateTime.now());
                nodeMapper.updateById(nodeEntity);

                // 保存上下文供下游使用，更新 currentInput 传给下一个节点
                context.put(nodeId, output);
                currentInput = output;

            } catch (Exception e) {
                // ================= 如果报错，更新节点状态为 failed =================
                nodeEntity.setStatus("failed");
                nodeEntity.setErrorMessage(e.getMessage());
                nodeEntity.setDurationMs((int)(System.currentTimeMillis() - startTime));
                nodeEntity.setEndedAt(LocalDateTime.now());
                nodeMapper.updateById(nodeEntity);

                throw new BizException(50000, "节点执行失败 [" + nodeId + "]: " + e.getMessage());
            }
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