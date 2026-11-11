package com.minicoze.server.workflow.service.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.entity.WorkflowRunNodeEntity;
import com.minicoze.server.workflow.mapper.WorkflowRunNodeMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class WorkflowEngine {

    private static final Logger log = LoggerFactory.getLogger(WorkflowEngine.class);

    /** error_message 列是 VARCHAR(1000)，落库前必须截断 */
    private static final int ERROR_MESSAGE_MAX_LENGTH = 1000;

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

                String output = executor.execute(currentNode, currentInput, traceId, agentId);

                nodeEntity.setOutput(objectMapper.valueToTree(output));
                nodeEntity.setStatus("success");
                nodeEntity.setDurationMs((int)(System.currentTimeMillis() - startTime));
                nodeEntity.setEndedAt(LocalDateTime.now());
                nodeMapper.updateById(nodeEntity);

                context.put(nodeId, output);
                currentInput = output;

            } catch (BusinessException e) {
                // 🔴 修正：业务异常以前直接 rethrow，节点行永远停在 running（悬挂）
                markNodeFailed(nodeEntity, startTime, traceId, e);
                throw e;
            } catch (Exception e) {
                markNodeFailed(nodeEntity, startTime, traceId, e);
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "节点执行失败 [" + nodeId + "]: " + e.getMessage());
            }
        }

        System.out.println("========== 工作流执行完毕 ==========");
        return parseToJsonNode(currentInput);
    }

    /**
     * 节点失败的统一处理：落库（摘要）+ 打日志（全文）。
     *
     * <p>为什么要分成两处：
     * <ul>
     *   <li><b>数据库</b>：error_message 是 VARCHAR(1000)，只能存摘要，用于列表展示与快速定位；</li>
     *   <li><b>日志</b>：完整 message 与堆栈，用于事后追查 —— 截断丢掉的那部分只在这里能找回。</li>
     * </ul>
     *
     * <p>异常分级：
     * <ul>
     *   <li>BusinessException 属于「预期内的业务失败」（工具不存在、参数非法），用 WARN，
     *       打完整 message 但不打堆栈，避免日志被无意义的栈刷屏；</li>
     *   <li>其他异常属于「预期外的系统故障」，用 ERROR 并带堆栈。</li>
     * </ul>
     */
    private void markNodeFailed(WorkflowRunNodeEntity nodeEntity, long startTime, String traceId, Throwable error) {
        long costMs = System.currentTimeMillis() - startTime;
        String rawMessage = (error == null)
                ? null
                : (error.getMessage() != null ? error.getMessage() : error.toString());
        String summary = truncate(rawMessage);

        // ① 全文进日志：这里不截断，message 有多长就记多长
        if (error instanceof BusinessException) {
            log.warn("节点执行失败(业务异常) nodeId={} nodeType={} traceId={} costMs={} msgLen={} msg={}",
                    nodeEntity.getNodeId(), nodeEntity.getNodeType(), traceId,
                    costMs, rawMessage == null ? 0 : rawMessage.length(), rawMessage);
        } else {
            log.error("节点执行失败(系统异常) nodeId={} nodeType={} traceId={} costMs={} msgLen={}",
                    nodeEntity.getNodeId(), nodeEntity.getNodeType(), traceId,
                    costMs, rawMessage == null ? 0 : rawMessage.length(), error);
        }

        // ② 摘要落库：消除 running 悬挂；超长会让 updateById 自己失败，所以必须截断
        nodeEntity.setStatus("failed");
        nodeEntity.setErrorMessage(summary);
        nodeEntity.setDurationMs((int) costMs);
        nodeEntity.setEndedAt(LocalDateTime.now());
        try {
            nodeMapper.updateById(nodeEntity);
        } catch (Exception persistError) {
            // 落库失败只记日志，绝不能覆盖调用方要抛出的原始异常
            log.error("节点失败状态落库失败 nodeId={} traceId={}", nodeEntity.getNodeId(), traceId, persistError);
        }
    }

    /** error_message 列为 VARCHAR(1000)，写库前统一截断（日志侧不截断） */
    private String truncate(String message) {
        if (message == null) {
            return null;
        }
        return message.length() <= ERROR_MESSAGE_MAX_LENGTH
                ? message
                : message.substring(0, ERROR_MESSAGE_MAX_LENGTH);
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