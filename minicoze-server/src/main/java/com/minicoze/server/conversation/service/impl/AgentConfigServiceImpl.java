package com.minicoze.server.conversation.service.impl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.model.AgentRuntimeContext;
import com.minicoze.server.common.model.agent.AgentInfo;
import com.minicoze.server.common.model.agent.AgentMetaBundle;
import com.minicoze.server.common.model.agent.KnowledgeBaseMeta;
import com.minicoze.server.common.model.agent.PluginToolMeta;
import com.minicoze.server.common.model.agent.WorkflowMeta;
import com.minicoze.server.config.TraceExecutorConfig;
import com.minicoze.server.conversation.service.AgentConfigService;
import com.minicoze.server.conversation.service.AgentInfoProvider;
import com.minicoze.server.conversation.service.KnowledgeBasePort;
import com.minicoze.server.conversation.service.ModelConnectionProvider;
import com.minicoze.server.conversation.service.PluginToolPort;
import com.minicoze.server.conversation.service.WorkflowPort;
import com.minicoze.server.security.TraceIdContext;

/**
 * {@link AgentConfigService} 实现：把 Agent 配置、模型连接、工具元数据装配成
 * 可下发给 Python 的运行时上下文。
 *
 * 数据源分属不同模块：Agent 配置取核心 A 的 {@link AgentInfo}，模型连接取基础 D 的
 * {@link ModelConnectionProvider}，工具元数据取本模块声明的三个端口
 * （{@link PluginToolPort} / {@link WorkflowPort} / {@link KnowledgeBasePort}）。
 * 端口由后续的适配器实现，本类不依赖也不修改队友模块的接口。
 *
 * 工具三路查询并行（总耗时取 max）；模型连接不并行——它是
 * {@code AgentInfo → modelConfigId → conn} 的链式依赖，且要在 prepare 事务内落库。
 */
@Service
public class AgentConfigServiceImpl implements AgentConfigService {

    private static final Logger log = LoggerFactory.getLogger(AgentConfigServiceImpl.class);

    /**
     * 历史轮数默认值。取 10 是为保持改造前行为不变（旧代码硬编码查 20 条 = 10 轮）。
     */
    private static final int DEFAULT_HISTORY_TURNS = 10;

    /** 历史轮数上限，防止配置写错把全部会话历史塞进 prompt。100 轮 ≈ 200 条消息。 */
    private static final int MAX_HISTORY_TURNS = 100;

    /** 工具名分隔符：{@code pluginCode + "__" + toolCode}，与 Python 侧一致 */
    private static final String PLUGIN_SEPARATOR = "__";

    /** 工作流工具名前缀，与 Python 侧一致 */
    private static final String WORKFLOW_PREFIX = "__workflow__";

    /** 元数据并行查询超时。主键批量查询正常 10ms 内返回，500ms 未回即视为对端异常。 */
    private static final long META_TIMEOUT_MS = 500L;

    /** 工具无入参时的空 schema。给 {} 而非 null：null 会让模型的函数定义不合法 */
    private static final Map<String, Object> EMPTY_PARAMETERS =
            Map.of("type", "object", "properties", Map.of());

    // 以下五个依赖统一用 ObjectProvider：对方模块尚未接入时容器里没有对应 Bean，
    // 直接注入会导致应用启动失败，故全部走 getIfAvailable() 判空降级。

    /** Agent 配置（核心 A） */
    private final ObjectProvider<AgentInfoProvider> agentInfoProvider;

    /** 模型连接（基础 D）：baseUrl / apiKey / modelName */
    private final ObjectProvider<ModelConnectionProvider> modelConnectionProvider;

    /** 插件工具元数据（核心 F，经本模块端口） */
    private final ObjectProvider<PluginToolPort> pluginToolPortProvider;

    /** 工作流元数据（核心 C，经本模块端口） */
    private final ObjectProvider<WorkflowPort> workflowPortProvider;

    /** 知识库元数据（核心 B，经本模块端口）。knowledge_base 表未落地，当前无实现 */
    private final ObjectProvider<KnowledgeBasePort> knowledgeBasePortProvider;

    /**
     * 承载 traceId 的线程池。必须用这个 Bean：单参
     * {@code supplyAsync(fn)} 走 commonPool 不经过 MDC 装饰器，会丢 traceId。
     */
    private final Executor traceExecutor;

    public AgentConfigServiceImpl(
            ObjectProvider<AgentInfoProvider> agentInfoProvider,
            ObjectProvider<ModelConnectionProvider> modelConnectionProvider,
            ObjectProvider<PluginToolPort> pluginToolPortProvider,
            ObjectProvider<WorkflowPort> workflowPortProvider,
            ObjectProvider<KnowledgeBasePort> knowledgeBasePortProvider,
            @Qualifier(TraceExecutorConfig.EXECUTOR_NAME) Executor traceExecutor) {
        this.agentInfoProvider = agentInfoProvider;
        this.modelConnectionProvider = modelConnectionProvider;
        this.pluginToolPortProvider = pluginToolPortProvider;
        this.workflowPortProvider = workflowPortProvider;
        this.knowledgeBasePortProvider = knowledgeBasePortProvider;
        this.traceExecutor = traceExecutor;
    }


    @Override
    public AgentRuntimeContext.AgentConfig build(AgentInfo info, AgentMetaBundle bundle, Long agentId) {
        if (info == null) {
            // 2026-10-29 合并核心 A 后语义已变：Adapter 已常驻容器（AgentInfoAdapter），
            //    这里不再代表「核心 A 未接入」。正常链路下 info 不会是 null——
            //    查不到 Agent / 未发布时核心 A 会直接抛 40400 / 40903。
            //    保留本分支只为防御：万一 provider 被摘掉或返回 null，
            //    让对话以「无工具、无系统提示词」的形式降级，而不是 NPE 打断整条链路。
            log.warn("[agent-config] AgentInfoProvider 未返回配置，按空配置降级 traceId={}",
                    TraceIdContext.get());
            return new AgentRuntimeContext.AgentConfig(
                    // 空配置也要带 agentId：工具流水按它归属，与配置是否接入无关
                    agentId, null, null, null, null, null,
                    "", null, null, 8192, null, Map.of(),
                      // 空配置没有协议：null 让下游按 openai 处理，与历史数据口径一致
                      null);
        }

        // baseUrl / apiKey 是密文，必须由基础 D 解密
        ModelConnectionProvider.ModelConnection conn = resolveConnection(info.modelConfigId());

        return new AgentRuntimeContext.AgentConfig(
                // 用调用方入参：AgentInfo 刻意不回传 agentId（请求参数里本来就有），
                //    但 Python 拿它当 plugin_invocation.agent_id（NOT NULL），
                //    填 null 会让插件/工作流调用 100% 报「agentId 为空」
                agentId,
                info.versionId(),
                info.modelConfigId(),
                // modelName 以 A 为准、D 兜底：A 体现 Agent 意图，且要落 agent_trace
                info.modelName() != null
                        ? info.modelName()
                        : (conn == null ? null : conn.modelName()),
                conn == null ? null : conn.baseUrl(),
                conn == null ? null : conn.apiKey(),
                info.systemPrompt() == null ? "" : info.systemPrompt(),
                info.temperature(),
                info.topP(),
                // 推理模型的思考 token 也占 max_tokens，4096 长推理时易被截断，故 8192 兜底
                info.maxTokens() != null ? info.maxTokens() : 8192,
                info.modelProvider(),
                buildExtra(info, bundle),
                // 协议必须透传给 Python：决定端点、鉴权头与流式帧解析。
                // 丢掉它 anthropic 模型会被按 OpenAI 调，报 404/401 却看不出根因
                conn == null ? null : conn.protocol());
    }

    /**
     * 只装配落库所需字段，不解密模型凭据。专供事务 + 行锁内的 prepare 阶段。
     *
     * 为什么不复用 {@link #build}：它会调 {@link #resolveConnection}，
     * 那是「基础 D 查库 + AES 解密 apiKey」两跳 IO，而 prepare 持有会话行锁。
     * 一次 10ms 的解密，在并发场景下会被放大成「同会话请求全排在 FOR UPDATE 上」。
     *
     * 本方法刻意不查 modelName 的兜底来源：{@code AgentInfo#modelName}
     * 来自 Agent 版本快照，正是要落 {@code agent_trace.model_name} 的值；
     * 拿不到就留 null，比为了兜一个展示字段去解密凭据划算。
     */
    @Override
    public AgentRuntimeContext.AgentConfig buildForTrace(AgentInfo info, Long agentId) {
        if (info == null) {
            return new AgentRuntimeContext.AgentConfig(
                    agentId, null, null, null, null, null,
                    "", null, null, 8192, null, Map.of(),
                      // 空配置没有协议：null 让下游按 openai 处理，与历史数据口径一致
                      null);
        }
        return new AgentRuntimeContext.AgentConfig(
                agentId,
                info.versionId(),
                info.modelConfigId(),
                // 只有这一路，且不触发 IO：modelName 直接来自 A 的快照
                info.modelName(),
                // baseUrl / apiKey 留空：落库用不到，streamTo 阶段才真正解密
                null,
                null,
                info.systemPrompt() == null ? "" : info.systemPrompt(),
                info.temperature(),
                info.topP(),
                info.maxTokens() != null ? info.maxTokens() : 8192,
                info.modelProvider(),
                // 工具元数据同理：prepare 阶段不查（AgentMetaBundle.empty() 由调用方传）
                Map.of(),
                // 协议与 baseUrl / apiKey 同一处境：本方法专供事务 + 行锁内的 prepare，
                // 刻意不解密凭据，自然也拿不到 protocol。null 由下游按 openai 处理。
                // 这条路径不参与真正的模型调用（只填落库字段），不影响 anthropic。
                null);
    }


    @Override
    public int historyTurns(AgentInfo info) {
        if (info == null) {
            log.warn("[agent-config] AgentInfoProvider 未返回配置，历史轮数用默认值 {}", DEFAULT_HISTORY_TURNS);
            return DEFAULT_HISTORY_TURNS;
        }

        Integer turns = info.historyTurns();
        // null = 字段未配置，用默认值；0 才是「明确不带历史」，不能混为一谈
        if (turns == null) {
            log.info("[agent-config] history_turns 未配置，用默认值 {}", DEFAULT_HISTORY_TURNS);
            return DEFAULT_HISTORY_TURNS;
        }

        if (turns < 0) {
            // 脏数据：负数无意义，当作未配置
            log.warn("[agent-config] history_turns 非法（负数），用默认值 {} raw={}",
                    DEFAULT_HISTORY_TURNS, turns);
            return DEFAULT_HISTORY_TURNS;
        }

        if (turns > MAX_HISTORY_TURNS) {
            // 截断而非照单全收：一条脏配置能烧掉几万 token
            log.warn("[agent-config] history_turns 超过上限，截断到 {} raw={}",
                    MAX_HISTORY_TURNS, turns);
            return MAX_HISTORY_TURNS;
        }

        // 0 是合法值：明确不带历史
        return turns;
    }


    /**
     * 取模型连接信息。三种「拿不到」处理方式不同：
     *
     * - {@code modelConfigId == null}：空连接（草稿态可空）
     * - 基础 D 未接入：空连接（占位态，Python 会报「模型服务地址未配置」）
     * - 模型不可用（不存在/停用/软删）：抛 40401。这是明确业务错误，
     *   静默降级会让人排查找错方向
     */
    private ModelConnectionProvider.ModelConnection resolveConnection(Long modelConfigId) {
        if (modelConfigId == null) {
            log.info("[agent-config] 该 Agent 版本未关联模型配置");
            return null;
        }

        ModelConnectionProvider provider = modelConnectionProvider.getIfAvailable();
        if (provider == null) {
            log.info("[model-connection] 基础 D 未接入，返回空连接 modelConfigId={}", modelConfigId);
            return null;
        }

        ModelConnectionProvider.ModelConnection conn = provider.get(modelConfigId);
        if (conn == null) {
            // 模型不存在/停用/软删 —— 业务错误，不能静默降级
            log.warn("[model-connection] 模型不可用 modelConfigId={}", modelConfigId);
            throw new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND,
                    "模型配置不存在或已停用: " + modelConfigId);
        }
        return conn;
    }


    /**
     * 并行拉取三路工具元数据。四条纪律：
     *
     * - 必须传 {@code traceExecutor}，否则丢 traceId
     * - 必须用 {@code get(timeout)} 而非 {@code join()}：join 无超时，慢查询会拖住整个对话
     * - 三路共享一个 500ms 总预算，不是每路各 500ms，否则最坏 1500ms，「并行」名不副实
     * - 任何一路失败/超时只降级该路为空，不让对话失败：工具与知识库是增强能力，缺了对话仍应正常
     */
    private AgentMetaBundle loadMetaInParallel(AgentInfo info) {
        // 快路径：一个都没绑，不必起线程
        if (!hasIds(info.plugins()) && !hasIds(info.workflows()) && !hasIds(info.kbs())) {
            return AgentMetaBundle.empty();
        }

        long startNanos = System.nanoTime();

        // 插件工具（核心 F，经本模块端口）
        CompletableFuture<List<PluginToolMeta>> pluginFuture = hasIds(info.plugins())
                ? CompletableFuture.supplyAsync(() -> {
                    PluginToolPort port = pluginToolPortProvider.getIfAvailable();
                    if (port == null) {
                        log.warn("[agent-config] 插件工具端口未接实现，跳过插件工具装配"
                                + "（等核心 F 代码到位后加适配器）");
                        return List.<PluginToolMeta>of();
                    }
                    return port.listAvailableTools(info.plugins());
                }, traceExecutor)
                : CompletableFuture.completedFuture(List.of());

        // 工作流（核心 C，经本模块端口）
        CompletableFuture<List<WorkflowMeta>> workflowFuture = hasIds(info.workflows())
                ? CompletableFuture.supplyAsync(() -> {
                    WorkflowPort port = workflowPortProvider.getIfAvailable();
                    if (port == null) {
                        log.warn("[agent-config] 工作流端口未接实现，跳过工作流工具装配"
                                + "（等核心 C 代码到位后加适配器）");
                        return List.<WorkflowMeta>of();
                    }
                    return port.listAvailable(info.workflows());
                }, traceExecutor)
                : CompletableFuture.completedFuture(List.of());

        // 知识库（核心 B，经本模块端口）
        CompletableFuture<List<KnowledgeBaseMeta>> kbFuture = hasIds(info.kbs())
                ? CompletableFuture.supplyAsync(() -> {
                    KnowledgeBasePort port = knowledgeBasePortProvider.getIfAvailable();
                    if (port == null) {
                        log.warn("[agent-config] 知识库端口未接实现，知识库绑定无法生效"
                                + "（knowledge_base 表未落地）");
                        return List.<KnowledgeBaseMeta>of();
                    }
                    return port.listBases(info.kbs());
                }, traceExecutor)
                : CompletableFuture.completedFuture(List.of());

        // 三路共用一个截止时间，而不是每路各等 500ms。
        //    老写法是三个独立的 get(500)，三路全超时总耗时 1500ms —— 那时日志里
        //    「三路并行，串行写法会是三者之和」就成了假话（实际正是三者之和）。
        //    正常情况三路都在 10ms 内返回，用剩余预算对它们毫无影响；
        //    只有对端真出问题时，才保证「最多拖 500ms」这个承诺成立。
        final long deadline = System.nanoTime()
                + TimeUnit.MILLISECONDS.toNanos(META_TIMEOUT_MS);

        // 也仍然是三个独立 try：异常隔离是第一位的。
        // 用 allOf 的话任一路失败就整体抛，另两路的成功结果全丢，比串行还差。
        List<PluginToolMeta> pluginTools = List.of();
        List<WorkflowMeta> workflows = List.of();
        List<KnowledgeBaseMeta> bases = List.of();
        // 记录本次「绑了但没查回来」的通道，最终写进 extra.degraded
        List<String> degraded = new ArrayList<>();

        try {
            pluginTools = pluginFuture.get(remainingMs(deadline), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();   // 恢复中断标志
            degraded.add("plugins");
            log.warn("[agent-config] 插件工具元数据查询被中断，本次不暴露插件工具");
        } catch (Exception ex) {
            degraded.add("plugins");
            log.warn("[agent-config] 插件工具元数据查询失败/超时，本次不暴露插件工具", ex);
        }
        try {
            workflows = workflowFuture.get(remainingMs(deadline), TimeUnit.MILLISECONDS);
            workflows = applyWorkflowSnapshotVersions(info, workflows);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            degraded.add("workflows");
            log.warn("[agent-config] 工作流元数据查询被中断，本次不暴露工作流工具");
        } catch (Exception ex) {
            degraded.add("workflows");
            log.warn("[agent-config] 工作流元数据查询失败/超时，本次不暴露工作流工具", ex);
        }
        try {
            bases = kbFuture.get(remainingMs(deadline), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            degraded.add("kbs");
            log.warn("[agent-config] 知识库元数据查询被中断，本次不启用知识库");
        } catch (Exception ex) {
            degraded.add("kbs");
            log.warn("[agent-config] 知识库元数据查询失败/超时，本次不启用知识库", ex);
        }

        long costMs = (System.nanoTime() - startNanos) / 1_000_000L;
        // 日志如实描述：只有本次真的没降级，「三路并行」这句话才成立；
        // 一旦 degraded 非空就把实情写出来，避免排查慢请求时被误导。
        log.info("[agent-config] 元数据装配耗时 {}ms（三路并行、共享 {}ms 总预算）"
                        + " plugins={} workflows={} bases={} degraded={} traceId={}",
                costMs, META_TIMEOUT_MS,
                pluginTools.size(), workflows.size(), bases.size(), degraded,
                TraceIdContext.get());

        return new AgentMetaBundle(pluginTools, workflows, bases, List.copyOf(degraded));
    }

    /** 发布运行必须使用 Agent 快照中的工作流版本，不能被工作流后来发布的新版本覆盖。 */
    private List<WorkflowMeta> applyWorkflowSnapshotVersions(AgentInfo info, List<WorkflowMeta> workflows) {
        if (info.bindingSnapshots() == null || info.bindingSnapshots().isEmpty() || workflows.isEmpty()) {
            return workflows;
        }
        Map<Long, Integer> versions = new LinkedHashMap<>();
        for (Map<String, Object> snapshot : info.bindingSnapshots()) {
            if (!"WORKFLOW".equals(snapshot.get("resourceType"))) continue;
            Long workflowId = toLong(snapshot.get("resourceId"));
            Integer versionNo = toInteger(snapshot.get("resourceVersion"));
            if (workflowId != null && versionNo != null) versions.put(workflowId, versionNo);
        }
        if (versions.isEmpty()) return workflows;
        return workflows.stream().map(workflow -> {
            Integer versionNo = versions.get(workflow.id());
            return versionNo == null ? workflow : new WorkflowMeta(workflow.id(), workflow.code(),
                    workflow.name(), workflow.description(), workflow.parameters(), versionNo);
        }).toList();
    }

    private Long toLong(Object value) {
        if (value instanceof Number number) return number.longValue();
        if (value == null || value.toString().isBlank()) return null;
        try { return Long.valueOf(value.toString()); }
        catch (NumberFormatException ignored) { return null; }
    }

    private Integer toInteger(Object value) {
        if (value instanceof Number number) return number.intValue();
        if (value == null || value.toString().isBlank()) return null;
        try { return Integer.valueOf(value.toString()); }
        catch (NumberFormatException ignored) { return null; }
    }

    /**
     * 取「距离共享截止时间还剩多少毫秒」，至少给 1ms。
     *
     * 给 1 而非 0 或负数：{@code get(0, ...)} 的语义是立即超时，
     * 传负数会抛 {@code IllegalArgumentException}。前一路吃光预算时，
     * 后面几路应当是「立刻拿已算好的结果，拿不到就降级」，而不是抛参数异常。
     */
    private static long remainingMs(long deadlineNanos) {
        long leftNanos = deadlineNanos - System.nanoTime();
        return leftNanos <= 0 ? 1L : TimeUnit.NANOSECONDS.toMillis(leftNanos);
    }

    private static boolean hasIds(List<Long> ids) {
        return ids != null && !ids.isEmpty();
    }


    /**
     * 组装可用工具清单。工具名编码是跨模块硬契约，改一个字符对面就 404：
     *
     *   -插件 {@code {pluginCode}__{toolCode}}，refId = pluginId——
     *       核心 F 的 invoke 路径是 {@code /tools/{pluginId}/{toolCode}/invoke}，
     *       pluginId 无法从工具名推导，必须靠 refId 下传；
     *   -工作流 {@code __workflow__{code}}，refId = workflow.id——核心 C 的 run 接口按 id 查。
     */
    private List<AgentRuntimeContext.AgentTool> buildTools(AgentMetaBundle bundle) {
        List<AgentRuntimeContext.AgentTool> tools = new ArrayList<>();

        // 插件
        for (PluginToolMeta t : bundle.pluginTools()) {
            if (t.pluginCode() == null || t.toolCode() == null || t.pluginId() == null) {
                // 拼不出工具名或定位不到插件就等于调不通，跳过而不是拼出 "null__xxx"
                log.warn("[agent-config] 插件工具缺 code/pluginId，跳过 pluginId={} toolId={}",
                        t.pluginId(), t.toolId());
                continue;
            }
            tools.add(new AgentRuntimeContext.AgentTool(
                    t.pluginCode() + PLUGIN_SEPARATOR + t.toolCode(),
                    t.description(),
                    t.parameters() == null || t.parameters().isEmpty()
                            ? EMPTY_PARAMETERS : t.parameters(),
                    t.pluginId(),   // refId 必填：invoke 路径要 pluginId
                    // pluginCode 也要下发：工具名是两段拼接，Python 只有拿到前缀
                    //    才能精确剥出 tool.code，不依赖「按第一个 __ 盲切」这种命名巧合。
                    //    V1.5.8 之后两侧 code 都不含 __，盲切碰巧也对，
                    //    但约束挡不住没跑迁移的环境，这层兜底要保留。
                    t.pluginCode()));
        }

        // 工作流
        for (WorkflowMeta w : bundle.workflows()) {
            if (w.code() == null) {
                log.warn("[agent-config] 工作流缺 code，跳过 id={}", w.id());
                continue;
            }
            tools.add(new AgentRuntimeContext.AgentTool(
                    WORKFLOW_PREFIX + w.code(),
                    // description 建表时未加 @NotBlank，可空，空时兜底成 name
                    w.description() != null && !w.description().isBlank()
                            ? w.description()
                            : w.name(),
                    w.parameters() == null || w.parameters().isEmpty()
                            ? EMPTY_PARAMETERS : w.parameters(),
                    w.id(),   // refId 必填：Python 靠它定位工作流
                    // 工作流不是插件，pluginCode 留空
                    null,
                    w.versionNo()));
        }

        log.info("[agent-config] 工具装配完成 plugins={} workflows={} total={}",
                bundle.pluginTools().size(), bundle.workflows().size(), tools.size());
        return tools;
    }

    /**
     * 组装 extra 透传字段。
     *
     * knowledgeEnabled 决定 Python 是否暴露知识库检索工具——不暴露是因为寒暄也去检索
     * 等于每次都花钱的向量库调用。kbInfos 把「有哪些库」写进工具描述，否则模型只能盲猜 query。
     */
    private Map<String, Object> buildExtra(AgentInfo info, AgentMetaBundle bundle) {
        Map<String, Object> extra = new LinkedHashMap<>();
        if (info.bindingSnapshots() != null && !info.bindingSnapshots().isEmpty()) {
            extra.put("bindingSnapshots", info.bindingSnapshots());
        }

        // 降级必须可观测：三路任一失败/超时只打 WARN 的话，用户感知是
        //    「Agent 忽然不查知识库了」，而 agent_trace 里没有任何字段记录这件事，
        //    只能靠 traceId 翻混杂的日志，事后无法统计降级频次。
        //    放进 extra 透传给 Python：它能提示用户，也能在自身日志里留痕。
        //    只在真降级时写，正常请求不多带一个空字段。
        if (bundle.degraded() != null && !bundle.degraded().isEmpty()) {
            extra.put("degraded", bundle.degraded());
        }

        if (bundle.bases() == null || bundle.bases().isEmpty()) {
            extra.put("knowledgeEnabled", false);
            return extra;
        }
        extra.put("knowledgeEnabled", true);
        // kbIds：核心 B 检索的显式库范围（与 agentId 二选一）
        extra.put("kbIds", bundle.bases().stream().map(KnowledgeBaseMeta::id).toList());
        // kbInfos：[{name, description}]，Python 用来生成工具描述
        extra.put("kbInfos", bundle.bases().stream()
                .map(b -> Map.of("name", b.name() == null ? "" : b.name(),
                        "description", b.description() == null ? "" : b.description()))
                .toList());
        return extra;
    }


    @Override
    public AgentRuntimeContext buildContext(AgentInfo info,
                                            List<AgentRuntimeContext.AgentMessage> history,
                                            String content,
                                            Map<String, Object> variables,
                                            Long conversationId,
                                            Long userMessageId,
                                            Long agentId) {
        List<AgentRuntimeContext.AgentMessage> messages = new ArrayList<>();
        if (history != null) {
            messages.addAll(history);
        }
        messages.add(new AgentRuntimeContext.AgentMessage("USER", content, null));

        // 先拉元数据再装配：build 的 extra 与 buildTools 都依赖它
        AgentMetaBundle bundle = info == null ? AgentMetaBundle.empty() : loadMetaInParallel(info);

        // traceId 不进报文体，只放日志兜底；HTTP 头会自动带 X-Trace-Id
        String traceId = TraceIdContext.get();
        return new AgentRuntimeContext(
                build(info, bundle, agentId),
                messages,
                buildTools(bundle),
                variables == null ? Map.of() : variables,
                conversationId,
                traceId,
                // 消息 id 只为让工具调用能回指「这是哪一轮提问里的调用」，
                // 落库归核心 F/C；本模块只负责送到 Python
                userMessageId);
    }
}
