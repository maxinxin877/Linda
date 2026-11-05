package com.minicoze.server.workflow.service.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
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

    public WorkflowEngine(NodeExecutorFactory executorFactory, ObjectMapper objectMapper, WorkflowRunNodeMapper nodeMapper) {
        this.executorFactory = executorFactory;
        this.objectMapper = objectMapper;
        this.nodeMapper = nodeMapper;
    }

    public JsonNode runWorkflow(CanvasGraphDTO graph, JsonNode initialInput, String traceId, Long runId, String agentId) {
        List<String> executionOrder = DagParser.getExecutionOrder(graph);
        Map<String, String> context = new HashMap<>();
        String currentInput = initialInput != null ? initialInput.toString() : "{}";

        if (!executionOrder.isEmpty()) {
            context.put(executionOrder.get(0), currentInput);
        }

        System.out.println("========== 工作流开始执行 ==========");
        System.out.println("执行顺序: " + executionOrder);

        for (String nodeId : executionOrder) {
            CanvasGraphDTO.Node currentNode = findNodeById(graph, nodeId);
            NodeExecutor executor = executorFactory.getExecutor(currentNode.getType());

            System.out.println("正在执行节点: [" + currentNode.getType() + "] " + nodeId);

            WorkflowRunNodeEntity nodeEntity = new WorkflowRunNodeEntity();
            nodeEntity.setRunId(runId);
            nodeEntity.setNodeId(nodeId);
            nodeEntity.setNodeType(currentNode.getType());
            nodeEntity.setInput(objectMapper.valueToTree(currentInput));

            nodeEntity.setStatus("running");
            nodeEntity.setStartedAt(LocalDateTime.now());
            nodeMapper.insert(nodeEntity);

            long startTime = System.currentTimeMillis();

            try {
                if (currentNode.getData() != null) {
                    String nodeDataStr = currentNode.getData().toString();
                    String resolvedDataStr = VariableResolver.resolve(nodeDataStr, context);
                    currentNode.setData(objectMapper.readTree(resolvedDataStr));
                }

                String output = executor.execute(currentNode, currentInput, traceId);

                nodeEntity.setOutput(objectMapper.valueToTree(output));
                nodeEntity.setStatus("success");
                nodeEntity.setDurationMs((int)(System.currentTimeMillis() - startTime));
                nodeEntity.setEndedAt(LocalDateTime.now());
                nodeMapper.updateById(nodeEntity);

                context.put(nodeId, output);
                currentInput = output;

            } catch (BusinessException e) {
                throw e;
            } catch (Exception e) {
                nodeEntity.setStatus("failed");
                nodeEntity.setErrorMessage(e.getMessage());
                nodeEntity.setDurationMs((int)(System.currentTimeMillis() - startTime));
                nodeEntity.setEndedAt(LocalDateTime.now());
                nodeMapper.updateById(nodeEntity);
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "节点执行失败 [" + nodeId + "]: " + e.getMessage());
            }
        }

        System.out.println("========== 工作流执行完毕 ==========");
        return parseToJsonNode(currentInput);
    }
    /**
     * 把节点输出字符串解析成 JsonNode。
     * 如果解析不了（比如是一段纯文本），就包一层 {"text": "..."}
     */
    private JsonNode parseToJsonNode(String output) {
        if (output == null || output.isBlank()) {
            return objectMapper.createObjectNode();
        }
        try {
            JsonNode node = objectMapper.readTree(output);
            if (node != null && node.isObject()) {
                // 🌟 核心修复：遍历对象的字段，如果发现某个字段的值是 JSON 字符串，自动再解析一次！
                com.fasterxml.jackson.databind.node.ObjectNode objNode = (com.fasterxml.jackson.databind.node.ObjectNode) node;
                objNode.fields().forEachRemaining(entry -> {
                    String val = entry.getValue().asText();
                    if (val != null && val.trim().startsWith("{") && val.trim().endsWith("}")) {
                        try {
                            // 尝试把转义的字符串重新解析成 JSON 对象
                            objNode.set(entry.getKey(), objectMapper.readTree(val));
                        } catch (Exception ignored) {}
                    }
                });
                return objNode;
            }
            return wrapText(output);
        } catch (Exception e) {
            return wrapText(output);
        }
    }

    private JsonNode wrapText(String text) {
        com.fasterxml.jackson.databind.node.ObjectNode node = objectMapper.createObjectNode();
        node.put("text", text);
        return node;
    }

    private CanvasGraphDTO.Node findNodeById(CanvasGraphDTO graph, String id) {
        return graph.getNodes().stream().filter(n -> n.getId().equals(id)).findFirst().orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "节点不存在: " + id));
    }
}