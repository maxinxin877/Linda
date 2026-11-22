package com.minicoze.server.workflow.service.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.support.JsonTruncator;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.entity.WorkflowRunNodeEntity;
import com.minicoze.server.workflow.mapper.WorkflowRunNodeMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 工作流执行引擎：按拓扑序逐个执行节点，条件分支未命中的子图记为 skipped。
 *
 * <p>数据流：每个节点拿「上一个实际执行节点的输出」当输入（线性），
 * 变量引用 {@code {{nodeId.field}}} 则可以从上下文里取任意已执行节点的输出。
 *
 * <p>条件节点是例外：它只做路由，<b>不推进</b>当前输入 —— 否则下游节点会拿到
 * {@code {"branch":"true"}} 这种没有业务含义的数据当输入。
 *
 * <p>跳过语义：条件节点执行后，把「未命中出口」下游、且不在「命中出口」下游的节点
 * 全部记为 skipped，并从后续拓扑排序中摘掉。v2 约定每条分支各自走到自己的 end，
 * 因此不做跨分支汇聚的数据合并；将来引入汇聚节点时需要在这里扩展。
 *
 * <h3>已知隐患（本轮只记录，不改实现）</h3>
 *
 * <p><b>1. run_node 落库没有事务边界。</b>
 * 本方法直接注入 {@link WorkflowRunNodeMapper} 逐条 insert/update，每个节点行都是
 * 独立提交（自动提交事务）。后果：进程在节点执行中途被 kill、容器被重启、
 * 数据库连接闪断时，已经插入的行会停在 {@code running}，既不会被回滚，
 * 也不会被本类补成 failed —— 前端看到的是「运行中」永远转圈。
 * 注意<b>不能</b>简单加 {@code @Transactional}：一次工作流可能跑几十秒到几分钟，
 * 长事务会长时间占住连接与行锁，把连接池拖死，比留下脏行更严重。
 * 正确方向是「补偿而非回滚」：启动时/定时任务扫描超过阈值仍为 running 的
 * workflow_run 与 run_node，统一标记为 failed（原因写「执行中断」）。
 *
 * <p><b>2. 拓扑排序按节点重复全量重算，复杂度 O(V·(V+E))。</b>
 * 见下方 while 循环里的说明。
 */
@Component
public class WorkflowEngine {

    private static final Logger log = LoggerFactory.getLogger(WorkflowEngine.class);

    /** error_message 列是 VARCHAR(1000)，落库前必须截断 */
    private static final int ERROR_MESSAGE_MAX_LENGTH = 1000;

    private static final String TYPE_CONDITION = "condition";
    private static final String TYPE_LLM = "llm";
    private static final String STATUS_SKIPPED = "skipped";

    private final NodeExecutorFactory executorFactory;
    private final ObjectMapper objectMapper;
    private final WorkflowRunNodeMapper nodeMapper;

    /**
     * 单次运行的总时长上限（毫秒），超时在「节点之间」检查并中断。
     *
     * <p>为什么要它：一期内只有各层 HTTP 超时（Java 调 Python 60s、模型 30s、
     * Python 侧 300s），一次运行可以合法地耗上十几分钟；工作流一多、Agent 一循环，
     * 表现就是「点了运行永远转圈、钱一直在烧」，且没有任何一处会主动喊停。
     *
     * <p>为什么只在节点之间检查：引擎是同步调用执行器，节点内部阻塞时本线程
     * 拿不到控制权（强杀需要可中断的 Future 或线程级取消，风险高于收益）。
     * 因此这里是「闸门」而非「定时器」——单个节点仍靠各自的 HTTP 超时兜底，
     * 整条链路的上限由这里保证。
     */
    private final long runTimeoutMs;

    /**
     * 单次运行允许的模型调用次数上限，超过即中断。
     *
     * <p>为什么要它：{@code model_calls} 一直是「只计数、无上限」。指标能看到，
     * 却没人拦，真实风险是循环/重试把同一笔额度反复烧光。
     * 计数值取自 LLM 节点输出的 {@code modelCalls}（Python 侧逐轮累加的真实次数），
     * 不在 Java 侧另起一个计数器 —— 否则两边口径会不一致。
     */
    private final int maxModelCalls;

    public WorkflowEngine(NodeExecutorFactory executorFactory, ObjectMapper objectMapper,
                          WorkflowRunNodeMapper nodeMapper,
                          @Value("${minicoze.workflow.run-timeout-ms:120000}") long runTimeoutMs,
                          @Value("${minicoze.workflow.max-model-calls:10}") int maxModelCalls) {
        this.executorFactory = executorFactory;
        this.objectMapper = objectMapper;
        this.nodeMapper = nodeMapper;
        this.runTimeoutMs = runTimeoutMs;
        this.maxModelCalls = maxModelCalls;
    }

    public JsonNode runWorkflow(CanvasGraphDTO graph, JsonNode initialInput, String traceId, Long runId, String agentId) {
        // 图级校验只做一次：单起点 + 无环。分支裁剪后的子图不再适用「单起点」规则，
        // 所以绝不能把这两条塞进下面的循环里。
        DagParser.assertSingleStart(graph);
        DagParser.getExecutionOrder(graph);

        Map<String, String> context = new HashMap<>();
        Set<String> executed = new LinkedHashSet<>();
        Set<String> skipped = new LinkedHashSet<>();

        String currentInput = initialInput != null ? initialInput.toString() : "{}";

        // 闸门起点：整条链路共用这一个截止时刻，不随分支/重试重置。
        long startedAtMs = System.currentTimeMillis();
        long deadlineMs = startedAtMs + runTimeoutMs;
        int modelCallsUsed = 0;

        while (true) {
            assertNotTimedOut(startedAtMs, deadlineMs, executed);
            // ⚠️ 性能隐患（已知，暂不改）：每执行一个节点就把整张图的入度表、邻接表
            // 重建一遍再跑一次 Kahn 拓扑排序。单次排序是 O(V+E)，循环 V 次后总开销
            // O(V·(V+E))；V=100、E=200 时约 3 万次操作，当前规模无感。
            // 之所以没有提前算好一份顺序反复用：条件分支会按 skipped 集合裁剪子图，
            // 裁剪后的可执行集合每次都可能不同，缓存一份顺序会算错。
            // 图规模上去（例如上千节点）时的正确做法是：
            // ① 运行前算一次拓扑序并缓存到 run 上下文；② 每轮只按 skipped 过滤该序列，
            // 而不是重新构图；③ 或用增量入度表（节点执行完只减其后继的入度）。
            List<String> order = DagParser.getExecutionOrder(graph, skipped);

            String nextNodeId = null;
            for (String id : order) {
                if (!executed.contains(id)) {
                    nextNodeId = id;
                    break;
                }
            }
            if (nextNodeId == null) {
                break;
            }

            CanvasGraphDTO.Node currentNode = findNodeById(graph, nextNodeId);
            NodeExecutor executor = executorFactory.getExecutor(currentNode.getType());

            // 模型调用额度检查放在「落 running 行之前」：被拦下的节点不应该在
            // 运行记录里留下一条只有开始时间、没有结束时间的假记录。
            if (TYPE_LLM.equals(currentNode.getType()) && modelCallsUsed >= maxModelCalls) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "模型调用次数超过上限 (" + modelCallsUsed + "/" + maxModelCalls + ")，已中断执行");
            }

            log.info("工作流节点开始执行 nodeId={} nodeType={} traceId={}", nextNodeId, currentNode.getType(), traceId);

            // ⚠️ 这一 insert 与后面的 updateById 各自独立提交（引擎未包事务）：
            // 进程若在执行中途退出，本行会永远停在 running。补齐手段见类注释「已知隐患 1」。
            WorkflowRunNodeEntity nodeEntity = new WorkflowRunNodeEntity();
            nodeEntity.setRunId(runId);
            nodeEntity.setNodeId(nextNodeId);
            nodeEntity.setNodeType(currentNode.getType());
            // 节点入参可能是上游整段输出（长文档、大 JSON），落库前统一压到 100KB：
            // 超限时换成截断标记对象，查询侧仍能判断「这里不全」，不会误当真实输入
            nodeEntity.setInput(JsonTruncator.truncate(objectMapper.valueToTree(currentInput)));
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

                // 只截落库的那份；下游 currentInput / context 用的仍是完整 output，
                // 截断不能影响执行语义
                nodeEntity.setOutput(JsonTruncator.truncate(objectMapper.valueToTree(output)));
                nodeEntity.setStatus("success");
                nodeEntity.setDurationMs((int) (System.currentTimeMillis() - startTime));
                nodeEntity.setEndedAt(LocalDateTime.now());
                nodeMapper.updateById(nodeEntity);

                context.put(nextNodeId, output);
                executed.add(nextNodeId);

                if (TYPE_LLM.equals(currentNode.getType())) {
                    modelCallsUsed += modelCallsOf(output);
                }

                if (TYPE_CONDITION.equals(currentNode.getType())) {
                    markSkippedBranch(graph, nextNodeId, output, executed, skipped);
                } else {
                    currentInput = output;
                }

            } catch (BusinessException e) {
                // 业务异常以前直接 rethrow，节点行永远停在 running（悬挂）
                markNodeFailed(nodeEntity, startTime, traceId, e);
                writeSkippedRows(runId, graph, skipped, executed);
                throw e;
            } catch (Exception e) {
                markNodeFailed(nodeEntity, startTime, traceId, e);
                writeSkippedRows(runId, graph, skipped, executed);
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "节点执行失败 [" + nextNodeId + "]: " + e.getMessage());
            }
        }

        // 分支未命中的节点补一行 skipped：前端按行渲染状态，不用自己算「哪些节点没出现」
        writeSkippedRows(runId, graph, skipped, executed);

        log.info("工作流执行完毕 runId={} executed={} skipped={}", runId, executed, skipped);
        return parseToJsonNode(currentInput);
    }

    /**
     * 记录条件分支的跳过集合。
     *
     * <p>规则：跑到「未命中出口」下游、且不在「命中出口」下游的节点，全部跳过。
     * 减去命中侧是为了兼容「两条分支后来汇合到同一节点」的画法 —— v2 虽然约定每条分支
     * 各自接 end，但用户很可能这么做，不能让汇合点被误跳。
     */
    private void markSkippedBranch(CanvasGraphDTO graph, String conditionNodeId, String output,
                                   Set<String> executed, Set<String> skipped) {
        String takenPort = parseBranch(output);
        if (takenPort == null) {
            log.warn("条件节点未输出 branch，无法裁剪分支 conditionNodeId={}", conditionNodeId);
            return;
        }
        String otherPort = "true".equals(takenPort) ? "false" : "true";

        Set<String> takenSide = downstreamOf(graph, conditionNodeId, takenPort);
        Set<String> otherSide = downstreamOf(graph, conditionNodeId, otherPort);

        int added = 0;
        for (String nodeId : otherSide) {
            if (executed.contains(nodeId) || takenSide.contains(nodeId)) {
                continue;
            }
            if (skipped.add(nodeId)) {
                added++;
            }
        }
        log.info("条件分支裁剪 conditionNodeId={} takenPort={} skippedNodes={} (新增 {})",
                conditionNodeId, takenPort, skipped, added);
    }

    /** 从条件节点的指定出口出发，收集所有可达下游节点（含间接） */
    private Set<String> downstreamOf(CanvasGraphDTO graph, String conditionNodeId, String port) {
        Set<String> visited = new LinkedHashSet<>();
        Deque<String> stack = new ArrayDeque<>();
        List<CanvasGraphDTO.Edge> edges = graph.getEdges() == null ? List.of() : graph.getEdges();

        for (CanvasGraphDTO.Edge edge : edges) {
            if (conditionNodeId.equals(edge.getSource()) && port.equals(edge.getSourceHandle())) {
                stack.push(edge.getTarget());
            }
        }
        while (!stack.isEmpty()) {
            String nodeId = stack.pop();
            if (!visited.add(nodeId)) {
                continue;
            }
            for (CanvasGraphDTO.Edge edge : edges) {
                if (nodeId.equals(edge.getSource())) {
                    stack.push(edge.getTarget());
                }
            }
        }
        return visited;
    }

    /**
     * 总超时闸门：在「取下一个节点之前」检查，超了就中断整轮运行。
     *
     * <p>抛业务异常（40000）而不是系统异常：超时是用户配置或图设计导致的预期结果，
     * 前端需要拿到可读原因（已跑多久、上限多少），而不是「服务内部错误」。
     * 已执行节点的数据保留在 run_node 里，前端仍能看到跑到哪一步。
     */
    private void assertNotTimedOut(long startedAtMs, long deadlineMs, Set<String> executed) {
        long now = System.currentTimeMillis();
        if (now <= deadlineMs) {
            return;
        }
        long costMs = now - startedAtMs;
        log.warn("工作流执行超时中断 costMs={} limitMs={} executed={}", costMs, runTimeoutMs, executed);
        throw new BusinessException(ErrorCode.PARAM_INVALID,
                "工作流执行超时（已运行 " + costMs + "ms，上限 " + runTimeoutMs + "ms），已中断；"
                        + "已完成节点: " + executed);
    }

    /**
     * 从 LLM 节点输出里取本轮真实模型调用次数。
     *
     * <p>兜底为 1：只要 LLM 节点跑成功了，至少发生了一次调用；输出里没有
     * {@code modelCalls} 只可能是老版本 Python 或字段被裁剪，按 1 计比按 0 计安全
     * —— 按 0 计会让熔断永远触发不了。
     */
    private int modelCallsOf(String output) {
        if (output == null || output.isBlank()) {
            return 1;
        }
        try {
            JsonNode node = objectMapper.readTree(output);
            JsonNode calls = node == null ? null : node.get("modelCalls");
            if (calls == null || calls.isNull()) {
                return 1;
            }
            int value = calls.asInt(1);
            return value > 0 ? value : 1;
        } catch (Exception e) {
            return 1;
        }
    }

    private String parseBranch(String output) {        if (output == null || output.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(output);
            JsonNode branch = node == null ? null : node.get("branch");
            if (branch == null || branch.isNull()) {
                return null;
            }
            String value = branch.asText();
            return "true".equals(value) || "false".equals(value) ? value : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 为跳过集合里的节点补记录；已执行的不补，持久化失败只告警不影响主流程 */
    private void writeSkippedRows(Long runId, CanvasGraphDTO graph, Set<String> skipped, Set<String> executed) {
        if (skipped == null || skipped.isEmpty()) {
            return;
        }
        for (String nodeId : skipped) {
            if (executed.contains(nodeId)) {
                continue;
            }
            try {
                CanvasGraphDTO.Node node = findNodeById(graph, nodeId);
                WorkflowRunNodeEntity entity = new WorkflowRunNodeEntity();
                entity.setRunId(runId);
                entity.setNodeId(nodeId);
                entity.setNodeType(node.getType());
                entity.setStatus(STATUS_SKIPPED);
                entity.setDurationMs(0);
                LocalDateTime now = LocalDateTime.now();
                entity.setStartedAt(now);
                entity.setEndedAt(now);
                nodeMapper.insert(entity);
            } catch (Exception e) {
                log.warn("跳过节点落库失败 runId={} nodeId={}", runId, nodeId, e);
            }
        }
    }

    /**
     * 节点失败的统一处理：落库（摘要）+ 打日志（全文）。
     *
     * <p>为什么要分成两处：
     * <ul>
     *   <li>数据库：error_message 是 VARCHAR(1000)，只能存摘要，用于列表展示与快速定位；</li>
     *   <li>日志：完整 message 与堆栈，用于事后追查 —— 截断丢掉的那部分只在这里能找回。</li>
     * </ul>
     *
     * <p>异常分级：业务异常属于「预期内的业务失败」（工具不存在、参数非法），用 WARN，
     * 打完整 message 但不打堆栈，避免日志被无意义的栈刷屏；
     * 其他异常属于「预期外的系统故障」，用 ERROR 并带堆栈。
     */
    private void markNodeFailed(WorkflowRunNodeEntity nodeEntity, long startTime, String traceId, Throwable error) {
        long costMs = System.currentTimeMillis() - startTime;
        String rawMessage = (error == null)
                ? null
                : (error.getMessage() != null ? error.getMessage() : error.toString());
        String summary = truncate(rawMessage);

        if (error instanceof BusinessException) {
            log.warn("节点执行失败(业务异常) nodeId={} nodeType={} traceId={} costMs={} msgLen={} msg={}",
                    nodeEntity.getNodeId(), nodeEntity.getNodeType(), traceId,
                    costMs, rawMessage == null ? 0 : rawMessage.length(), rawMessage);
        } else {
            log.error("节点执行失败(系统异常) nodeId={} nodeType={} traceId={} costMs={} msgLen={}",
                    nodeEntity.getNodeId(), nodeEntity.getNodeType(), traceId,
                    costMs, rawMessage == null ? 0 : rawMessage.length(), error);
        }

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
                // 遍历对象的字段，如果发现某个字段的值是 JSON 字符串，自动再解析一次
                com.fasterxml.jackson.databind.node.ObjectNode objNode = (com.fasterxml.jackson.databind.node.ObjectNode) node;
                objNode.fields().forEachRemaining(entry -> {
                    String val = entry.getValue().asText();
                    if (val != null && val.trim().startsWith("{") && val.trim().endsWith("}")) {
                        try {
                            objNode.set(entry.getKey(), objectMapper.readTree(val));
                        } catch (Exception ignored) {
                        }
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
        return graph.getNodes().stream()
                .filter(n -> n.getId().equals(id))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "节点不存在: " + id));
    }
}
