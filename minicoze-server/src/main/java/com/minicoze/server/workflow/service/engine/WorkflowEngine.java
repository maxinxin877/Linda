package com.minicoze.server.workflow.service.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.support.JsonTruncator;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.entity.WorkflowRunNodeEntity;
import com.minicoze.server.workflow.mapper.WorkflowRunNodeMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.minicoze.server.security.TraceIdContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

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
    private static final String TYPE_LOOP = "loop";
    private static final String TYPE_START = "start";
    private static final String TYPE_HTTP = "http";
    private static final String STATUS_SKIPPED = "skipped";

    /** 循环默认轮数上限；用户可在节点里调小，调大也越不过硬上限 */
    private static final int DEFAULT_MAX_ITERATIONS = 20;
    private static final int HARD_MAX_ITERATIONS = 100;

    /**
     * 单节点重试硬上限。
     *
     * 为什么是 2 而不是让用户随便填：一次重试就是一次真实的外部调用
     * （模型按 token 计费、HTTP 可能重复下单）。配上 agent 那种一跑几十节点的工作流，
     * 上限开大等于把账单乘上倍数，收益却很小 —— 连挂三次基本是配置或对方服务挂了。
     */
    private static final int HARD_MAX_NODE_RETRIES = 2;

    /** 重试前的等待基数，第 n 次重试等 n 倍，避免瞬时抖动的两次请求背靠背打过去 */
    private static final long RETRY_BACKOFF_MS = 200L;

    /**
     * 允许节点级重试的类型。
     *
     * 只放「调用外部服务、失败常是瞬时故障」的两类：llm 调 Python、http 调第三方。
     * 插件不在这里：PluginService 内部已经有传输层重试（minicoze.plugin.max-attempts），
     * 引擎再来一层会让同一个请求发 2×2 次，排障时分不清是谁重试的。
     */
    private static final java.util.Set<String> RETRYABLE_TYPES = java.util.Set.of(TYPE_LLM, TYPE_HTTP);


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

    /**
     * 单次运行允许发起的 HTTP 请求次数上限。
     *
     * <p>为什么需要：HTTP 节点能打任意公网地址，循环体里放一个 HTTP 节点就是
     * 「一次运行打 N 次外部接口」。没有上限时，画布上一个 20 轮的循环就能把对方打成 DDoS，
     * 而调用记录里只会看到一次「成功的运行」。
     */
    private final int maxHttpCalls;

    /**
     * 中止请求登记表：接口线程写、引擎线程读。
     *
     * <p>为什么不是「直接杀掉线程」：引擎是同步调用执行器，节点内部阻塞时本线程
     * 没有可中断点；强杀要么丢连接、要么让已发出的模型调用收不到回包。
     * 因此这里和超时同一个策略——在节点之间检查，当前节点跑完就停。
     */
    private final WorkflowRunCancellationRegistry cancellationRegistry;

    /**
     * 单节点超时用的执行线程池。
     *
     * <p>为什么要把节点扔到另一个线程里跑：引擎本身是同步调用执行器，节点内部阻塞时
     * 本线程没有可中断点，只能等它自己返回。要让「单个节点最多 N 毫秒」真正生效，
     * 唯一可靠的办法是换个线程跑、本线程 {@code get(timeout)} 掐表。
     *
     * <p>超时后能做的只有 {@code cancel(true)}：给执行器一个中断信号。
     * HttpClient 会响应中断，LLM 的 RestTemplate 调用则不保证立刻返回 ——
     * 因此「节点已判超时，但底层那次调用可能还跑了一会儿」是这套方案的已知代价，
     * 它换来的是「整条运行不会被一个慢节点拖死」。
     */
    private final ExecutorService nodeWatchdog;

    /**
     * 测试用构造器：HTTP 额度固定 10、中止表独立。生产装配走下面带 {@code @Autowired} 的那个。
     */
    public WorkflowEngine(NodeExecutorFactory executorFactory, ObjectMapper objectMapper,
                          WorkflowRunNodeMapper nodeMapper, long runTimeoutMs, int maxModelCalls) {
        this(executorFactory, objectMapper, nodeMapper, runTimeoutMs, maxModelCalls, 10);
    }

    /**
     * 测试用构造器：中止表独立，测试里要验证中止就自己 new 一个传进来。
     */
    public WorkflowEngine(NodeExecutorFactory executorFactory, ObjectMapper objectMapper,
                          WorkflowRunNodeMapper nodeMapper, long runTimeoutMs, int maxModelCalls,
                          int maxHttpCalls) {
        this(executorFactory, objectMapper, nodeMapper, runTimeoutMs, maxModelCalls, maxHttpCalls,
                new WorkflowRunCancellationRegistry());
    }

    @Autowired
    public WorkflowEngine(NodeExecutorFactory executorFactory, ObjectMapper objectMapper,
                          WorkflowRunNodeMapper nodeMapper,
                          @Value("${minicoze.workflow.run-timeout-ms:120000}") long runTimeoutMs,
                          @Value("${minicoze.workflow.max-model-calls:10}") int maxModelCalls,
                          @Value("${minicoze.workflow.max-http-calls:10}") int maxHttpCalls,
                          WorkflowRunCancellationRegistry cancellationRegistry) {
        this.executorFactory = executorFactory;
        this.objectMapper = objectMapper;
        this.nodeMapper = nodeMapper;
        this.runTimeoutMs = runTimeoutMs;
        this.maxModelCalls = maxModelCalls;
        this.maxHttpCalls = maxHttpCalls;
        this.cancellationRegistry = cancellationRegistry;
        this.nodeWatchdog = newWatchdog();
    }

    /**
     * 守护线程池：daemon 保证不会拖住 JVM 退出；空闲线程会被回收，
     * 因为节点超时不是常态，没必要常驻一堆线程。
     */
    private static ExecutorService newWatchdog() {
        AtomicInteger seq = new AtomicInteger(1);
        return Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "wf-node-" + seq.getAndIncrement());
            t.setDaemon(true);
            return t;
        });
    }

    @PreDestroy
    public void shutdownWatchdog() {
        nodeWatchdog.shutdownNow();
    }

    public JsonNode runWorkflow(CanvasGraphDTO graph, JsonNode initialInput, String traceId, Long runId, String agentId) {
        // 图级校验只做一次：单起点 + 无环。分支裁剪后的子图不再适用「单起点」规则，
        // 所以绝不能把这两条塞进下面的循环里。
        // 循环体节点按约定不接主流程连线，入度恒为 0，必须排除在「起点」之外。
        Set<String> loopBodyNodeIds = loopBodyNodeIds(graph);
        DagParser.assertSingleStart(graph, loopBodyNodeIds);
        DagParser.getExecutionOrder(graph, Set.of());

        Map<String, String> context = new HashMap<>();
        Set<String> executed = new LinkedHashSet<>();
        Set<String> skipped = new LinkedHashSet<>();

        String currentInput = initialInput != null ? initialInput.toString() : "{}";

        // 闸门：整条运行共用一个预算，循环体内的节点也在这份预算里扣
        RunBudget budget = new RunBudget(runTimeoutMs, maxModelCalls, maxHttpCalls);

        while (true) {
            budget.assertNotTimedOut(executed);
            assertNotCancelled(runId, executed);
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
                if (!executed.contains(id) && !loopBodyNodeIds.contains(id)) {
                    nextNodeId = id;
                    break;
                }
            }
            if (nextNodeId == null) {
                break;
            }

            CanvasGraphDTO.Node currentNode = findNodeById(graph, nextNodeId);
            // 循环没有独立执行器：它要驱动「循环体节点」反复执行，只有引擎知道拓扑与预算，
            // 所以这里刻意不查 executorFactory，走到下面的 executeLoop
            boolean isLoop = TYPE_LOOP.equals(currentNode.getType());
            NodeExecutor executor = isLoop ? null : executorFactory.getExecutor(currentNode.getType());

            // 模型调用与 HTTP 请求的额度检查放在「落 running 行之前」：被拦下的节点不应该在
            // 运行记录里留下一条只有开始时间、没有结束时间的假记录。
            budget.assertModelCallQuota(currentNode.getType());
            budget.assertHttpCallQuota(currentNode.getType());

            log.info("工作流节点开始执行 nodeId={} nodeType={} traceId={}", nextNodeId, currentNode.getType(), traceId);

            // ⚠️ 这一 insert 与后面的 updateById 各自独立提交（引擎未包事务）：
            // 进程若在执行中途退出，本行会永远停在 running。补齐手段见类注释「已知隐患 1」。
            WorkflowRunNodeEntity nodeEntity = new WorkflowRunNodeEntity();
            nodeEntity.setRunId(runId);
            nodeEntity.setNodeId(nextNodeId);
            nodeEntity.setNodeType(currentNode.getType());
            // 节点入参常是上游整段输出（长文档、大 JSON），落库前压到 100KB：
            // 超限换成截断标记对象，查询侧能看出「这里不全」，不会误当真实输入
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

                String output = isLoop
                        ? executeLoop(graph, currentNode, nextNodeId, context, currentInput, traceId, agentId,
                                runId, budget, executed)
                        : executeWithRetry(currentNode, executor, currentInput, traceId, agentId, runId, budget, executed);

                // 只截落库的那份；下游 currentInput 与 context 用的仍是完整 output，
                // 截断不能影响执行语义
                nodeEntity.setOutput(JsonTruncator.truncate(objectMapper.valueToTree(output)));
                nodeEntity.setStatus("success");
                nodeEntity.setDurationMs((int) (System.currentTimeMillis() - startTime));
                nodeEntity.setEndedAt(LocalDateTime.now());
                nodeMapper.updateById(nodeEntity);

                context.put(nextNodeId, output);
                executed.add(nextNodeId);

                if (TYPE_LLM.equals(currentNode.getType())) {
                    budget.recordModelCalls(modelCallsOf(output));
                }
                if (TYPE_HTTP.equals(currentNode.getType())) {
                    budget.recordHttpCall();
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
     * 中止闸门：用户点了「中止」就在这里中断，交给上层把运行记成 failed。
     *
     * 为什么只抛异常、不自己写终态：终态的写法有四处（同步失败、异步失败、超时、
     * 正常结束），由 WorkflowServiceImpl 统一收口才不会漏字段（endedAt / durationMs）。
     * 引擎只管「停下来」。
     *
     * 消息里带已完成节点，是因为前端看到 failed 后第一件事就是问「跑到哪一步了」，
     * 而中止不像节点失败那样有 failedNodeId 可指。
     */
    private void assertNotCancelled(Long runId, Set<String> executed) {
        if (cancellationRegistry != null && cancellationRegistry.isRequested(runId)) {
            // 消费掉登记：否则这个 runId 的残留会让同一进程里的后续判断一直命中
            cancellationRegistry.clear(runId);
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "运行已被用户中止，已中断；已完成节点: " + executed);
        }
    }

    /**
     * 执行节点，必要时按节点配置的 maxRetries 重试。
     *
     * 只对 TransientNodeFailureException 重试：那是执行器自己声明的「传输层/超时」失败。
     * 参数错、没配模型、表达式非法这类错误重试一百次也是同样结果，只会多烧钱，
     * 所以它们在执行器里仍是普通 BusinessException，到这里直接被抛上去。
     *
     * 重试之间会重新过一遍预算与中止闸门：否则「用户点了中止」或「整轮已超时」
     * 之后还要再等 400ms 才停，体验上像是没反应。
     */
    private String executeWithRetry(CanvasGraphDTO.Node node, NodeExecutor executor, String input, String traceId,
                                    String agentId, Long runId, RunBudget budget, Set<String> executed) {
        int maxRetries = maxRetriesOf(node);
        int attempt = 0;
        while (true) {
            try {
                return executeUnderNodeTimeout(node, executor, input, traceId, agentId);
            } catch (TransientNodeFailureException e) {
                if (attempt >= maxRetries) {
                    throw e;
                }
                attempt++;
                long waitMs = RETRY_BACKOFF_MS * attempt;
                log.warn("节点执行失败，准备第 {} 次重试 nodeId={} waitMs={} reason={} traceId={}",
                        attempt, node.getId(), waitMs, e.getMessage(), traceId);
                sleepBeforeRetry(waitMs);
                budget.assertNotTimedOut(executed);
                assertNotCancelled(runId, executed);
            }
        }
    }

    /**
     * 在「单节点超时」下执行一个节点。
     *
     * <p>没有配 {@code timeoutMs} 的节点直接同步执行：多开一个线程只为原样转发，
     * 反而把栈和上下文（traceId 之类依赖 ThreadLocal 的东西）搞复杂了。
     *
     * <p>为什么超时要还原成 BusinessException：调用方看到的应当是「这个节点超时了」，
     * 而不是「有个线程被中断了」。重试与否也由它决定 —— 超时算瞬时故障，值得重试。
     */
    private String executeUnderNodeTimeout(CanvasGraphDTO.Node node, NodeExecutor executor, String input,
                                          String traceId, String agentId) {
        long timeoutMs = nodeTimeoutOf(node);
        if (timeoutMs <= 0) {
            return executor.execute(node, input, traceId, agentId);
        }

        // 跨线程必须把上下文搬过去：traceId 是 ThreadLocal（日志里会丢），
        // SecurityContext 影响执行器里的归属校验（插件/知识库会读当前用户）。
        // 见 TraceIdContext 的类注释：新增第三方线程入口时这两套覆盖不到，必须自己搬。
        String inheritedTraceId = TraceIdContext.get();
        SecurityContext inheritedSecurity = SecurityContextHolder.getContext();

        Future<String> future = nodeWatchdog.submit(() -> {
            SecurityContext previous = SecurityContextHolder.getContext();
            SecurityContextHolder.setContext(inheritedSecurity);
            TraceIdContext.bind(inheritedTraceId);
            try {
                return executor.execute(node, input, traceId, agentId);
            } finally {
                TraceIdContext.clear();
                SecurityContextHolder.setContext(previous);
            }
        });
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // 中断交给执行器自己收尾：能响应中断的（HttpClient）会立刻退出，
            // 不响应的那次调用会自然结束，结果被丢弃
            future.cancel(true);
            log.warn("节点执行超时 nodeId={} nodeType={} timeoutMs={} traceId={}",
                    node.getId(), node.getType(), timeoutMs, traceId);
            throw new TransientNodeFailureException(ErrorCode.PARAM_INVALID,
                    "节点执行超时（" + timeoutMs + "ms）");
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.PARAM_INVALID, "节点执行被中断");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof BusinessException be) {
                throw be;
            }
            throw new BusinessException(ErrorCode.INTERNAL_ERROR,
                    cause == null ? "节点执行失败" : String.valueOf(cause.getMessage()));
        }
    }

    /**
     * 读节点上的超时（毫秒）。0 表示不设节点级上限，只受整轮超时约束。
     *
     * <p>下限 100ms 是防止有人填个 1 把节点必然打死；上限 10 分钟是为了让
     * 「单节点等着看结果」这类调试参数不至于把整轮预算吃光。
     */
    private long nodeTimeoutOf(CanvasGraphDTO.Node node) {
        if (node == null || node.getData() == null) {
            return 0;
        }
        long configured = node.getData().path("timeoutMs").asLong(0);
        if (configured <= 0) {
            return 0;
        }
        return Math.min(Math.max(configured, 100L), 600_000L);
    }

    /**
     * 读节点上的重试次数，钳到 [0, HARD_MAX_NODE_RETRIES]。
     *
     * 默认 0（不重试）：老画布没有这个字段，行为必须和以前完全一样；
     * 想让某个节点更抗抖动，用户自己在节点配置里填数字。
     */
    private int maxRetriesOf(CanvasGraphDTO.Node node) {
        if (node == null || node.getData() == null || !RETRYABLE_TYPES.contains(node.getType())) {
            return 0;
        }
        int configured = node.getData().path("maxRetries").asInt(0);
        if (configured <= 0) {
            return 0;
        }
        return Math.min(configured, HARD_MAX_NODE_RETRIES);
    }

    private void sleepBeforeRetry(long waitMs) {
        try {
            Thread.sleep(waitMs);
        } catch (InterruptedException e) {
            // 恢复中断标记：线程池里的线程被中断后如果不复位，下一次提交的同线程任务会立刻又抛
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.PARAM_INVALID, "节点重试等待被中断");
        }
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

    /** 收集所有循环节点声明的循环体节点 id（它们只能由循环驱动） */
    private Set<String> loopBodyNodeIds(CanvasGraphDTO graph) {
        Set<String> ids = new LinkedHashSet<>();
        if (graph.getNodes() == null) {
            return ids;
        }
        for (CanvasGraphDTO.Node node : graph.getNodes()) {
            if (!TYPE_LOOP.equals(node.getType()) || node.getData() == null) {
                continue;
            }
            String bodyNodeId = node.getData().path("bodyNode").asText("");
            if (!bodyNodeId.isBlank()) {
                ids.add(bodyNodeId);
            }
        }
        return ids;
    }

    /**
     * 循环节点：把「循环体节点」按 items/count 反复执行，然后输出汇总。
     *
     * <p>为什么由引擎驱动而不是做成一个 {@link NodeExecutor}：循环要反复调用别的节点，
     * 要跨轮共享同一份超时/模型调用预算，还要把每轮写成一条带 iteration 的运行记录。
     * 这三件事执行器都拿不到（接口只有 node + input + traceId + agentId）。
     *
     * <p>每轮循环体都有独立的执行记录行（同一个 nodeId、不同 iteration），
     * 否则「跑到第 3 轮挂了」在流水里根本看不出来。
     */
    private String executeLoop(CanvasGraphDTO graph, CanvasGraphDTO.Node loopNode, String loopNodeId,
                               Map<String, String> context, String input, String traceId, String agentId,
                               Long runId, RunBudget budget, Set<String> executed) throws Exception {
        JsonNode data = loopNode.getData() == null ? objectMapper.createObjectNode() : loopNode.getData();

        String bodyNodeId = data.path("bodyNode").asText("");
        if (bodyNodeId.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "循环节点 [" + loopNodeId + "] 未指定循环体节点（bodyNode）");
        }
        CanvasGraphDTO.Node bodyNode = findNodeById(graph, bodyNodeId);
        String bodyType = bodyNode.getType();
        if (TYPE_CONDITION.equals(bodyType) || TYPE_LOOP.equals(bodyType) || TYPE_START.equals(bodyType)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "循环节点 [" + loopNodeId + "] 的循环体不能是 " + bodyType + " 节点");
        }
        NodeExecutor bodyExecutor = executorFactory.getExecutor(bodyType);

        String itemVar = data.path("itemVar").asText("item");
        if (itemVar.isBlank()) {
            itemVar = "item";
        }
        int maxIterations = data.path("maxIterations").asInt(DEFAULT_MAX_ITERATIONS);
        if (maxIterations <= 0) {
            maxIterations = DEFAULT_MAX_ITERATIONS;
        }
        if (maxIterations > HARD_MAX_ITERATIONS) {
            maxIterations = HARD_MAX_ITERATIONS;
        }
        // continue：某轮失败只记失败、继续下一轮；fail（默认）：立刻中断整条运行
        boolean continueOnError = "continue".equalsIgnoreCase(data.path("onItemError").asText("fail"));

        LoopItems plan = resolveLoopItems(data, loopNodeId, maxIterations);

        // 循环体的 data 是模板：每轮都要从这份原始模板重新解析，
        // 不能拿上一轮替换过的结果当模板（否则第二轮会把第一轮的值当变量名再解析一次）
        JsonNode rawBodyData = bodyNode.getData() == null ? null : bodyNode.getData().deepCopy();

        List<String> outputs = new ArrayList<>(plan.items().size());
        int failed = 0;
        try {
            for (int i = 0; i < plan.items().size(); i++) {
                // 跨轮也要检查超时：单轮很快、轮数很多时，整轮超时只能在这里兑现
                budget.assertNotTimedOut(executed);
                // 同理，中止请求也必须在轮与轮之间兑现：20 轮 LLM 的循环里
                // 如果只在外层节点之间检查，用户点了中止还要等整轮跑完才停
                assertNotCancelled(runId, executed);
                budget.assertModelCallQuota(bodyType);
                budget.assertHttpCallQuota(bodyType);

                ObjectNode iterContext = buildIterationContext(loopNodeId, itemVar, plan.items().get(i), i);
                String iterContextJson = iterContext.toString();

                if (rawBodyData != null) {
                    String resolved = VariableResolver.resolve(rawBodyData.toString(),
                            withLoopContext(context, loopNodeId, itemVar, iterContextJson));
                    bodyNode.setData(objectMapper.readTree(resolved));
                }

                WorkflowRunNodeEntity row = new WorkflowRunNodeEntity();
                row.setRunId(runId);
                row.setNodeId(bodyNodeId);
                row.setNodeType(bodyType);
                row.setIteration(i + 1);
                row.setInput(JsonTruncator.truncate(iterContext));
                row.setStatus("running");
                row.setStartedAt(LocalDateTime.now());
                nodeMapper.insert(row);

                long startTime = System.currentTimeMillis();
                try {
                    // 循环体同样享受节点级重试：一轮里 LLM 抖一下就整批失败，
                    // 对批处理场景是最难受的失败模式
                    String out = executeWithRetry(bodyNode, bodyExecutor, iterContextJson, traceId, agentId,
                            runId, budget, executed);
                    row.setOutput(JsonTruncator.truncate(objectMapper.valueToTree(out)));
                    row.setStatus("success");
                    row.setDurationMs((int) (System.currentTimeMillis() - startTime));
                    row.setEndedAt(LocalDateTime.now());
                    nodeMapper.updateById(row);
                    if (TYPE_LLM.equals(bodyType)) {
                        budget.recordModelCalls(modelCallsOf(out));
                    }
                    if (TYPE_HTTP.equals(bodyType)) {
                        budget.recordHttpCall();
                    }
                    outputs.add(out);
                } catch (BusinessException e) {
                    markNodeFailed(row, startTime, traceId, e);
                    failed++;
                    if (!continueOnError) {
                        throw e;
                    }
                } catch (Exception e) {
                    markNodeFailed(row, startTime, traceId, e);
                    failed++;
                    if (!continueOnError) {
                        throw new BusinessException(ErrorCode.INTERNAL_ERROR,
                                "循环体节点执行失败 [" + bodyNodeId + "] 第 " + (i + 1) + " 轮: " + e.getMessage());
                    }
                }
            }
        } finally {
            // 循环体已被本节点消化掉，不能让主流程再单独跑一次
            executed.add(bodyNodeId);
            if (rawBodyData != null) {
                bodyNode.setData(rawBodyData);
            }
        }

        ObjectNode result = objectMapper.createObjectNode();
        ArrayNode itemsNode = result.putArray("items");
        for (String out : outputs) {
            itemsNode.add(toJsonOrText(out));
        }
        result.put("count", plan.items().size());
        result.put("failed", failed);
        result.put("truncated", plan.truncated());
        return result.toString();
    }

    /**
     * 解析循环要跑几轮、每轮拿什么数据。
     *
     * <p>array 模式的 items 是变量引用，引擎已经把 {@code {{n1.list}}} 替换成数组文本，
     * 所以这里可能拿到「数组」也可能拿到「装着 JSON 数组的字符串」，两种都要认。
     * 超过上限不报错而是截断并标记 truncated：「只跑前 20 条」是更常见的诉求，
     * 直接失败会让人以为配置错了。
     */
    private LoopItems resolveLoopItems(JsonNode data, String loopNodeId, int maxIterations) {
        String mode = data.path("mode").asText("array");
        if ("count".equalsIgnoreCase(mode)) {
            int count = data.path("count").asInt(0);
            if (count <= 0) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "循环节点 [" + loopNodeId + "] 的循环次数必须大于 0（当前 " + count + "）");
            }
            int actual = Math.min(count, maxIterations);
            List<JsonNode> items = new ArrayList<>(actual);
            for (int i = 0; i < actual; i++) {
                items.add(objectMapper.getNodeFactory().numberNode(i));
            }
            return new LoopItems(items, actual < count);
        }

        JsonNode raw = data.get("items");
        JsonNode array = raw;
        if (raw != null && raw.isTextual()) {
            String text = raw.asText().trim();
            try {
                array = objectMapper.readTree(text);
            } catch (Exception e) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "循环节点 [" + loopNodeId + "] 的 items 不是合法 JSON 数组: " + preview(text));
            }
        }
        if (array == null || !array.isArray()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "循环节点 [" + loopNodeId + "] 的 items 必须是数组（当前值: "
                            + (raw == null ? "空" : preview(raw.asText())) + "）");
        }
        List<JsonNode> items = new ArrayList<>(array.size());
        array.forEach(items::add);
        boolean truncated = items.size() > maxIterations;
        if (truncated) {
            items = new ArrayList<>(items.subList(0, maxIterations));
        }
        return new LoopItems(items, truncated);
    }

    /**
     * 每轮给循环体提供的数据：item 本身 + 序号。
     *
     * <p>暴露三个名字而不是一个：{@code {{loop_1.name}}}（按节点 id，与其它节点引用一致）、
     * {@code {{item.name}}}（itemVar 默认值）、{@code {{loop_1._index}}/{{loop_1._iteration}}}
     * （0 起/1 起两套，前者给数组下标用，后者给人看）。
     * item 不是对象时无法展开字段，统一放到 {@code value} 里。
     */
    private ObjectNode buildIterationContext(String loopNodeId, String itemVar, JsonNode item, int index) {
        ObjectNode node = objectMapper.createObjectNode();
        if (item != null && item.isObject()) {
            node.setAll((ObjectNode) item);
        } else {
            node.set("value", item == null ? objectMapper.getNodeFactory().nullNode() : item);
        }
        node.put("_index", index);
        node.put("_iteration", index + 1);
        return node;
    }

    /** 循环上下文是每轮新增的两个 key，其余上下文（上游节点输出）保持不变 */
    private Map<String, String> withLoopContext(Map<String, String> context, String loopNodeId,
                                                String itemVar, String iterContextJson) {
        Map<String, String> scoped = new HashMap<>(context);
        scoped.put(loopNodeId, iterContextJson);
        if (!itemVar.equals(loopNodeId)) {
            scoped.put(itemVar, iterContextJson);
        }
        return scoped;
    }

    private JsonNode toJsonOrText(String value) {
        if (value == null || value.isBlank()) {
            return objectMapper.getNodeFactory().textNode("");
        }
        try {
            return objectMapper.readTree(value);
        } catch (Exception e) {
            return objectMapper.getNodeFactory().textNode(value);
        }
    }

    private String preview(String text) {
        if (text == null) {
            return "空";
        }
        return text.length() <= 80 ? text : text.substring(0, 80) + "…";
    }

    /** 循环计划：跑哪些 item、是否因为超过上限被截断 */
    private record LoopItems(List<JsonNode> items, boolean truncated) {
    }

    /**
     * 单次运行的预算：总时长截止时刻 + 已消耗的模型调用次数。
     *
     * <p>抽成对象是因为循环体也要扣同一份额度 —— 如果各自持有局部变量，
     * 循环里跑 20 轮 LLM 就能绕过上限，熔断形同虚设。
     */
    private static final class RunBudget {

        private final long runTimeoutMs;
        private final int maxModelCalls;
        private final int maxHttpCalls;
        private final long startedAtMs;
        private final long deadlineMs;
        private int modelCallsUsed;
        private int httpCallsUsed;

        RunBudget(long runTimeoutMs, int maxModelCalls, int maxHttpCalls) {
            this.runTimeoutMs = runTimeoutMs;
            this.maxModelCalls = maxModelCalls;
            this.maxHttpCalls = maxHttpCalls;
            this.startedAtMs = System.currentTimeMillis();
            this.deadlineMs = startedAtMs + runTimeoutMs;
        }

        /**
         * 总超时闸门：在「取下一个节点之前」检查，超了就中断整轮运行。
         *
         * <p>抛业务异常（40000）而不是系统异常：超时是用户配置或图设计导致的预期结果，
         * 前端需要拿到可读原因（已跑多久、上限多少），而不是「服务内部错误」。
         * 已执行节点的数据保留在 run_node 里，前端仍能看到跑到哪一步。
         */
        void assertNotTimedOut(Set<String> executed) {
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
         * 模型调用额度：只在「下一个要执行的节点是 LLM」时拦，且拦在落 running 行之前。
         *
         * <p>循环体的每一轮也走这里，所以「20 轮 LLM」会按真实次数累计并被拦。
         */
        void assertModelCallQuota(String nodeType) {
            if (!TYPE_LLM.equals(nodeType) || modelCallsUsed < maxModelCalls) {
                return;
            }
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "模型调用次数超过上限 (" + modelCallsUsed + "/" + maxModelCalls + ")，已中断执行");
        }

        void recordModelCalls(int calls) {
            modelCallsUsed += calls;
        }

        /**
         * HTTP 请求额度：只在「下一个要执行的节点是 HTTP」时拦。
         *
         * <p>与模型额度不同，这里按「节点次数」计而不是按响应内容计：HTTP 节点一次执行就是一次外部请求，
         * 无论成功失败都算数（失败重试也是真实请求）。循环体里放 HTTP 节点时，
         * 每轮都会扣一次，所以 20 轮 = 20 次请求会被拦在第 N 轮。
         */
        void assertHttpCallQuota(String nodeType) {
            if (!TYPE_HTTP.equals(nodeType) || httpCallsUsed < maxHttpCalls) {
                return;
            }
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "HTTP 请求次数超过上限 (" + httpCallsUsed + "/" + maxHttpCalls + ")，已中断执行");
        }

        void recordHttpCall() {
            httpCallsUsed++;
        }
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

    private String parseBranch(String output) {
        if (output == null || output.isBlank()) {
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
