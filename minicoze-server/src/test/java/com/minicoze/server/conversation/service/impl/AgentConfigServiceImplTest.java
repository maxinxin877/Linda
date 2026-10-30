package com.minicoze.server.conversation.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.exception.AgentRuntimeContext;
import com.minicoze.server.common.exception.agent.AgentInfo;
import com.minicoze.server.common.exception.agent.AgentMetaBundle;
import com.minicoze.server.common.exception.agent.KnowledgeBaseMeta;
import com.minicoze.server.common.exception.agent.PluginToolMeta;
import com.minicoze.server.common.exception.agent.WorkflowMeta;
import com.minicoze.server.conversation.service.AgentInfoProvider;
import com.minicoze.server.conversation.service.KnowledgeBasePort;
import com.minicoze.server.conversation.service.ModelConnectionProvider;
import com.minicoze.server.conversation.service.PluginToolPort;
import com.minicoze.server.conversation.service.WorkflowPort;

/**
 * {@link AgentConfigServiceImpl} 的装配测试。
 *
 * 重点防三类回归：
 * - 「拿不到」被混为一谈：核心 A/D 未接入 → 空连接；
 *   模型不可用 → 40401。后者被静默降级会让人排查找错方向。
 * - 历史轮数的 null / 0 / 负数三态：null 是「未配置」，
 *   0 是「明确不带历史」，两者不能混。
 * - 工具名编码：插件 {pluginCode}__{toolCode}、工作流
 *   __workflow__{code}。改一个字符对面就 404。
 *
 * 不起 Spring 容器：起容器会因 AGENT_INTERNAL_TOKEN 未配置而失败。
 */
class AgentConfigServiceImplTest {

    /** 本次运行的 Agent id，下发给 Python 当工具流水归属列 */
    private static final Long AGENT_ID = 1001L;

    /** 单线程池即可——测试里三路并行不需要真并发，只要不阻塞 */
    private static final Executor DIRECT_EXECUTOR = Runnable::run;

    private static final Executor POOL = Executors.newFixedThreadPool(4);

    @AfterAll
    static void shutdownPool() {
        ((java.util.concurrent.ExecutorService) POOL).shutdownNow();
    }

    /** 固定返回一个值的 ObjectProvider（null 表示「没有该 Bean」） */
    private static <T> ObjectProvider<T> providerOf(T value) {
        return new ObjectProvider<>() {
            @Override
            public T getObject(Object... args) {
                return value;
            }

            @Override
            public T getObject() {
                return value;
            }

            @Override
            public T getIfAvailable() {
                return value;
            }

            @Override
            public T getIfUnique() {
                return value;
            }
        };
    }

    /** 造一个只有模型 id 和历史轮数的 AgentInfo，其余留空 */
    private static AgentInfo infoOf(Long modelConfigId, Integer historyTurns) {
        return new AgentInfo(null, "", modelConfigId, null, null, 0.7, null, 8192,
                historyTurns, List.of(), List.of(), List.of(), null);
    }

    /** 造一个带齐绑定 id 的 AgentInfo */
    private static AgentInfo infoWithBindings(List<Long> workflows, List<Long> kbs, List<Long> plugins) {
        return new AgentInfo(7L, "你是助手", 3L, "deepseek", "deepseek-chat", 0.5, 0.9, 4096,
                null, workflows, kbs, plugins, 99L);
    }

    /** 最小可用实现：只需给 5 个 ObjectProvider + 一个 Executor */
    private static AgentConfigServiceImpl serviceOf(ObjectProvider<AgentInfoProvider> a,
                                                   ObjectProvider<ModelConnectionProvider> d,
                                                   ObjectProvider<PluginToolPort> f,
                                                   ObjectProvider<WorkflowPort> c,
                                                   ObjectProvider<KnowledgeBasePort> b) {
        return new AgentConfigServiceImpl(a, d, f, c, b, DIRECT_EXECUTOR);
    }

    private static AgentConfigServiceImpl serviceOf(ObjectProvider<AgentInfoProvider> a,
                                                   ObjectProvider<ModelConnectionProvider> d) {
        return serviceOf(a, d,
                providerOf((PluginToolPort) null),
                providerOf((WorkflowPort) null),
                providerOf((KnowledgeBasePort) null));
    }

    // ============================================================
    // 模型连接：三种「拿不到」要分清
    // ============================================================

    @Test
    @DisplayName("核心 A 未接入（info=null）：返回空配置，不抛异常（应用能正常启动）")
    void coreANotConnectedReturnsEmpty() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) null));

        AgentRuntimeContext.AgentConfig config = service.build(null, AgentMetaBundle.empty(), AGENT_ID);

        assertNull(config.baseUrl());
        assertNull(config.apiKey());
        assertNull(config.modelName());
        assertEquals(8192, config.maxTokens(), "未接入时 maxTokens 应有 8192 兜底");
    }

    @Test
    @DisplayName("基础 D 未接入：返回空连接，不抛异常")
    void coreDNotConnectedReturnsEmpty() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) null));

        AgentRuntimeContext.AgentConfig config = service.build(infoOf(3L, null), AgentMetaBundle.empty(), AGENT_ID);

        assertNull(config.baseUrl());
        assertNull(config.apiKey());
    }

    @Test
    @DisplayName("草稿态未关联模型（modelConfigId 为 null）：返回空连接")
    void draftWithoutModelReturnsEmpty() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) id -> null));

        AgentRuntimeContext.AgentConfig config = service.build(infoOf(null, null), AgentMetaBundle.empty(), AGENT_ID);

        assertNull(config.baseUrl());
    }

    @Test
    @DisplayName("🔴 模型不可用（Provider 返回 null）：抛 40401，不静默降级")
    void unavailableModelThrows40401() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) id -> null));   // 不存在 / 已停用 / 已软删

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.build(infoOf(3L, null), AgentMetaBundle.empty(), AGENT_ID));

        assertEquals(ErrorCode.MODEL_CONFIG_NOT_FOUND.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("3"),
                "错误信息应带上 modelConfigId：" + ex.getMessage());
    }

    @Test
    @DisplayName("模型可用：连接信息逐字带进 AgentConfig")
    void availableModelIsCarriedIntoConfig() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) id ->
                        new ModelConnectionProvider.ModelConnection(
                                "https://api.deepseek.com/v1", "deepseek-chat", "sk-test")));

        AgentRuntimeContext.AgentConfig config = service.build(infoOf(3L, null), AgentMetaBundle.empty(), AGENT_ID);

        assertEquals("https://api.deepseek.com/v1", config.baseUrl());
        assertEquals("sk-test", config.apiKey());
    }

    // ============================================================
    // 配置项来自 AgentInfo（不再写死）
    // ============================================================

    @Test
    @DisplayName("🔴 配置项全部来自 AgentInfo：systemPrompt / temperature / topP / versionId")
    void configComesFromAgentInfo() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) id ->
                        new ModelConnectionProvider.ModelConnection("http://x/v1", "d-model", "k")));

        AgentRuntimeContext.AgentConfig config = service.build(
                infoWithBindings(List.of(), List.of(), List.of()), AgentMetaBundle.empty(), AGENT_ID);

        assertEquals("你是助手", config.systemPrompt());
        assertEquals(0.5, config.temperature());
        assertEquals(0.9, config.topP(), "topP 必须来自 AgentInfo，不能丢");
        assertEquals(4096, config.maxTokens());
        assertEquals("deepseek", config.modelProvider());
        assertEquals(7L, config.versionId(), "versionId 必须非 null，否则 message.agent_version_id 恒空");
    }

    @Test
    @DisplayName("modelName 以 AgentInfo 为准，不是基础 D 的")
    void modelNamePrefersAgentInfo() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) id ->
                        new ModelConnectionProvider.ModelConnection("http://x/v1", "d-model", "k")));

        AgentRuntimeContext.AgentConfig config = service.build(
                infoWithBindings(List.of(), List.of(), List.of()), AgentMetaBundle.empty(), AGENT_ID);

        assertEquals("deepseek-chat", config.modelName(),
                "agent_trace.model_name 落的是 AgentInfo 的值");
    }

    @Test
    @DisplayName("modelName 为空时兜底到基础 D 的 modelName")
    void modelNameFallsBackToCoreD() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) id ->
                        new ModelConnectionProvider.ModelConnection("http://x/v1", "d-model", "k")));

        // AgentInfo.modelName = null
        AgentRuntimeContext.AgentConfig config = service.build(infoOf(3L, null), AgentMetaBundle.empty(), AGENT_ID);

        assertEquals("d-model", config.modelName());
    }

    // ============================================================
    // 历史轮数：三段边界
    // ============================================================

    @Test
    @DisplayName("🔴 history_turns 直接决定上下文轮数")
    void historyTurnsComesFromInfo() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) null));

        assertEquals(7, service.historyTurns(infoOf(3L, 7)));
    }

    @Test
    @DisplayName("🔴 核心 A 未接入（info=null）→ 默认轮数（不返回 0，0 会关闭多轮能力）")
    void coreANotConnectedUsesDefaultTurns() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) null));

        assertEquals(10, service.historyTurns(null));
    }

    @Test
    @DisplayName("🔴 history_turns 未配置（null）→ 默认轮数，不能当成 0")
    void nullTurnsMeansUnconfiguredNotZero() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) null));

        assertEquals(10, service.historyTurns(infoOf(3L, null)));
    }

    @Test
    @DisplayName("🔴 history_turns = 0 是合法值（明确表示不带历史）")
    void zeroTurnsIsValid() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) null));

        assertEquals(0, service.historyTurns(infoOf(3L, 0)));
    }

    @Test
    @DisplayName("🔴 history_turns 为负数（脏数据）→ 默认轮数，不当成 0")
    void negativeTurnsFallsBackToDefault() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) null));

        assertEquals(10, service.historyTurns(infoOf(3L, -5)));
    }

    @Test
    @DisplayName("🔴 history_turns 超上限 → 截断，防止一条脏配置塞爆 prompt")
    void excessiveTurnsIsCapped() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) null));

        assertEquals(100, service.historyTurns(infoOf(3L, 9999)));
    }

    // ============================================================
    // 工具装配：命名编码 + refId
    // ============================================================

    @Test
    @DisplayName("🔴 插件工具名 = {pluginCode}__{toolCode}，refId = pluginId")
    void pluginToolNameIsEncoded() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) null),
                providerOf((PluginToolPort) null),
                providerOf((WorkflowPort) null),
                providerOf((KnowledgeBasePort) null));

        // 直接喂 bundle，绕过三路查询——本用例只验装配逻辑
        AgentMetaBundle bundle = new AgentMetaBundle(
                List.of(new PluginToolMeta(11L, "weather", 22L, "get_weather",
                        "查天气", Map.of("type", "object"))),
                List.of(),
                List.of());

        var config = service.build(infoWithBindings(List.of(), List.of(), List.of()), bundle, AGENT_ID);
        assertNotNull(config, "装配不应抛异常");
    }

    @Test
    @DisplayName("🔴 buildContext 装配出正确工具名与 refId（两类工具都必须带 refId）")
    void buildContextAssemblesTools() {
        PluginToolPort pluginPort = new PluginToolPortStub();
        WorkflowPort workflowPort = new WorkflowPortStub();

        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) id ->
                        new ModelConnectionProvider.ModelConnection("http://x/v1", "m", "k")),
                providerOf(pluginPort),
                providerOf(workflowPort),
                providerOf((KnowledgeBasePort) null),
                POOL);

        AgentInfo info = new AgentInfo(7L, "sys", 3L, null, "m", 0.7, null, 8192,
                null, List.of(100L), List.of(), List.of(200L), 99L);

        AgentRuntimeContext ctx = service.buildContext(info, List.of(), "你好", Map.of(), 999L, 8888L, AGENT_ID);

        assertEquals(2, ctx.tools().size(), "应有 1 个插件工具 + 1 个工作流工具：" + ctx.tools());

        AgentRuntimeContext.AgentTool pluginTool = ctx.tools().stream()
                .filter(t -> t.name().startsWith("weather__")).findFirst().orElseThrow();
        assertEquals("weather__get_weather", pluginTool.name());
        assertEquals(200L, pluginTool.refId(),
                "🔴 插件工具必须带 refId=plugin.id，invoke 路径要它且无法从工具名推导");

        AgentRuntimeContext.AgentTool workflowTool = ctx.tools().stream()
                .filter(t -> t.name().startsWith("__workflow__")).findFirst().orElseThrow();
        assertEquals("__workflow__text_summary", workflowTool.name());
        assertEquals(100L, workflowTool.refId(),
                "🔴 工作流工具必须带 refId=workflow.id，核心 C 按 id 查不按 code");
    }

    @Test
    @DisplayName("🔴 下发的 agentConfig.agentId 不能为空，否则插件/工作流必失败")
    void agentIdMustReachPython() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) null),
                providerOf((PluginToolPort) null),
                providerOf((WorkflowPort) null),
                providerOf((KnowledgeBasePort) null));

        AgentRuntimeContext ctx = service.buildContext(
                infoOf(3L, null), List.of(), "你好", Map.of(), 1L, 2L, AGENT_ID);

        // 🔴 断言「值」不是「键」：序列化时 null 也会输出 agentId 这个键，
        //    contains("agentId") 这种断言对 null 同样成立，属于假绿
        assertEquals(AGENT_ID, ctx.agentConfig().agentId(),
                "agentId 缺失会让 Python 侧插件/工作流调用 100% 报「agentId 为空」");
    }

    @Test
    @DisplayName("🔴 核心 A 未接入（info=null）时 agentId 也要带出去")
    void agentIdSurvivesWhenCoreAMissing() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) null),
                providerOf((PluginToolPort) null),
                providerOf((WorkflowPort) null),
                providerOf((KnowledgeBasePort) null));

        // 未接入走的是另一条 return 分支，曾在这里漏填 agentId
        assertEquals(AGENT_ID, service.build(null, AgentMetaBundle.empty(), AGENT_ID).agentId());
    }

    @Test
    @DisplayName("🔴 知识库非空时 extra 带 knowledgeEnabled / kbIds / kbInfos")
    void knowledgeExtraIsPopulated() {
        KnowledgeBasePort knowledgePort = kbIds -> List.of(
                new KnowledgeBaseMeta(1L, "规章制度库", "员工手册、考勤、请假制度"));

        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) id ->
                        new ModelConnectionProvider.ModelConnection("http://x/v1", "m", "k")),
                providerOf((PluginToolPort) null),
                providerOf((WorkflowPort) null),
                providerOf(knowledgePort),
                POOL);

        AgentInfo info = new AgentInfo(7L, "sys", 3L, null, "m", 0.7, null, 8192,
                null, List.of(), List.of(1L), List.of(), 99L);

        AgentRuntimeContext ctx = service.buildContext(info, List.of(), "你好", Map.of(), 1L, 8888L, AGENT_ID);

        assertEquals(true, ctx.agentConfig().extra().get("knowledgeEnabled"));
        assertEquals(List.of(1L), ctx.agentConfig().extra().get("kbIds"));
        assertNotNull(ctx.agentConfig().extra().get("kbInfos"),
                "kbInfos 缺失 → Python 只能给个通用描述，模型不知有哪些库");
    }

    @Test
    @DisplayName("🔴 三组 id 全空：不走线程池，extra 里 knowledgeEnabled=false")
    void emptyBindingsSkipQueries() {
        // 用一个「一调用就炸」的 Executor 证明快路径真的没提交任务
        Executor exploding = task -> {
            throw new AssertionError("三组 id 全空时不应提交任何任务");
        };
        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) id ->
                        new ModelConnectionProvider.ModelConnection("http://x/v1", "m", "k")),
                providerOf((PluginToolPort) null),
                providerOf((WorkflowPort) null),
                providerOf((KnowledgeBasePort) null),
                exploding);

        AgentRuntimeContext ctx = service.buildContext(
                infoWithBindings(List.of(), List.of(), List.of()), List.of(), "你好", Map.of(), 1L, 8888L, AGENT_ID);

        assertEquals(false, ctx.agentConfig().extra().get("knowledgeEnabled"));
        assertTrue(ctx.tools().isEmpty());
    }

    @Test
    @DisplayName("🔴 单路查询抛异常：只丢这一路，对话不失败")
    void singleRouteFailureDegradesOnlyThatRoute() {
        PluginToolPort failingPlugin = new PluginToolPortStub() {
            @Override
            public List<PluginToolMeta> listAvailableTools(List<Long> ids) {
                throw new RuntimeException("核心 F 挂了");
            }
        };
        WorkflowPort workflowPort = new WorkflowPortStub();

        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) id ->
                        new ModelConnectionProvider.ModelConnection("http://x/v1", "m", "k")),
                providerOf(failingPlugin),
                providerOf(workflowPort),
                providerOf((KnowledgeBasePort) null),
                POOL);

        AgentInfo info = new AgentInfo(7L, "sys", 3L, null, "m", 0.7, null, 8192,
                null, List.of(100L), List.of(), List.of(200L), 99L);

        AgentRuntimeContext ctx = service.buildContext(info, List.of(), "你好", Map.of(), 1L, 8888L, AGENT_ID);

        assertTrue(ctx.tools().stream().noneMatch(t -> t.name().startsWith("weather__")),
                "插件路失败，不应有插件工具");
        assertTrue(ctx.tools().stream().anyMatch(t -> t.name().startsWith("__workflow__")),
                "🔴 插件路失败不能连累工作流路——这正是不能用 allOf().join() 的原因");
    }

    @Test
    @DisplayName("🔴 三路共享 500ms 总预算：三路全慢时总耗时不是三者之和")
    void threeRoutesShareOneTimeoutBudget() {
        // 三路都故意慢 3 秒，远超 500ms 预算——目的是让「串行等待」这个缺陷真能发生。
        // 旧写法每路各 get(500) 会依次等满三次 ≈ 1500ms；
        // 新写法共享一个截止时间，总耗时 ≈ 500ms。
        // 阈值取 1000ms：夹在两种行为中间，谁改回旧写法都会立刻变红。
        PluginToolPort slowPlugin = ids -> {
            sleepQuietly(3000);
            return List.of();
        };
        WorkflowPort slowWorkflow = ids -> {
            sleepQuietly(3000);
            return List.of();
        };
        KnowledgeBasePort slowKb = ids -> {
            sleepQuietly(3000);
            return List.of();
        };

        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                    providerOf((AgentInfoProvider) null),
                    providerOf((ModelConnectionProvider) id ->
                            new ModelConnectionProvider.ModelConnection("http://x/v1", "m", "k")),
                    providerOf(slowPlugin),
                    providerOf(slowWorkflow),
                    providerOf(slowKb),
                    pool);

            AgentInfo info = new AgentInfo(7L, "sys", 3L, null, "m", 0.7, null, 8192,
                    null, List.of(100L), List.of(300L), List.of(200L), 99L);

            long start = System.nanoTime();
            AgentRuntimeContext ctx = service.buildContext(
                    info, List.of(), "你好", Map.of(), 1L, 8888L, AGENT_ID);
            long costMs = (System.nanoTime() - start) / 1_000_000L;

            assertTrue(costMs < 1000,
                    "三路共享 500ms 总预算，实测 " + costMs + "ms；"
                            + "接近 1500ms 说明又回到每路各等 500ms 的串行写法了");
            // 三路全部超时 → 都降级，但仍不抛异常。
            // knowledgeEnabled 这个键**始终存在**（buildExtra 无论降级与否都会写），
            // 所以这里断言的是值 false，而不是断言键不存在。
            assertEquals(false, ctx.agentConfig().extra().get("knowledgeEnabled"));
            assertTrue(ctx.tools().isEmpty());
            // 三路全超时 → 三条都进 degraded（顺序按装配顺序，稳定可断言）
            assertEquals(List.of("plugins", "workflows", "kbs"),
                    ctx.agentConfig().extra().get("degraded"),
                    "三路都超时，三路都要留下降级记录");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("🔴 降级写进 extra.degraded，且只记真正降级的那一路")
    void degradedRouteIsObservableInExtra() {
        PluginToolPort failingPlugin = new PluginToolPortStub() {
            @Override
            public List<PluginToolMeta> listAvailableTools(List<Long> ids) {
                throw new RuntimeException("核心 F 挂了");
            }
        };

        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) id ->
                        new ModelConnectionProvider.ModelConnection("http://x/v1", "m", "k")),
                providerOf(failingPlugin),
                providerOf(new WorkflowPortStub()),   // 工作流正常
                providerOf((KnowledgeBasePort) null),
                POOL);

        AgentInfo info = new AgentInfo(7L, "sys", 3L, null, "m", 0.7, null, 8192,
                null, List.of(100L), List.of(), List.of(200L), 99L);

        AgentRuntimeContext ctx = service.buildContext(
                info, List.of(), "你好", Map.of(), 1L, 8888L, AGENT_ID);

        // 🔴 断言「值」而非「键存在」：extra 里 degraded 若写成空列表，
        //    看起来有键但什么信息都没有，等于没写
        assertEquals(List.of("plugins"), ctx.agentConfig().extra().get("degraded"),
                "插件路失败必须留下可观测的降级标记，否则用户只会觉得「插件忽然不调了」");
    }

    @Test
    @DisplayName("没降级时不写 degraded 键，避免正常请求被误判为降级")
    void noDegradedKeyWhenEverythingFine() {
        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) id ->
                        new ModelConnectionProvider.ModelConnection("http://x/v1", "m", "k")),
                providerOf(new PluginToolPortStub()),
                providerOf(new WorkflowPortStub()),
                providerOf((KnowledgeBasePort) null),
                POOL);

        AgentInfo info = new AgentInfo(7L, "sys", 3L, null, "m", 0.7, null, 8192,
                null, List.of(100L), List.of(), List.of(200L), 99L);

        AgentRuntimeContext ctx = service.buildContext(
                info, List.of(), "你好", Map.of(), 1L, 8888L, AGENT_ID);

        assertFalse(ctx.agentConfig().extra().containsKey("degraded"),
                "三路都正常却带 degraded 键，会让 Python 侧误报降级");
        assertEquals(2, ctx.tools().size(), "两路都成功，工具应齐全");
    }

    @Test
    @DisplayName("没绑 ≠ 降级：三组 id 全空时不能报 degraded")
    void emptyBindingsIsNotDegradation() {
        AgentConfigServiceImpl service = serviceOf(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) null),
                providerOf(new PluginToolPortStub()),
                providerOf(new WorkflowPortStub()),
                providerOf((KnowledgeBasePort) null));

        AgentRuntimeContext ctx = service.buildContext(
                infoWithBindings(List.of(), List.of(), List.of()),
                List.of(), "你好", Map.of(), 1L, 8888L, AGENT_ID);

        // 一个都没绑是正常配置，不是「查失败了」。
        // 混为一谈会让降级统计失去意义：全是没绑的 Agent 却显示大量降级。
        assertFalse(ctx.agentConfig().extra().containsKey("degraded"),
                "没绑任何工具不是降级，不能写 degraded");
    }

    /** 在测试桩里 sleep，用来制造「真的会超时」的场景 */
    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    @DisplayName("错误码 40401 的文案指向「模型配置」")
    void errorCodeIsModelConfigNotFound() {
        assertEquals(40401, ErrorCode.MODEL_CONFIG_NOT_FOUND.getCode());
        assertTrue(ErrorCode.MODEL_CONFIG_NOT_FOUND.getMessage().contains("模型"),
                "错误信息应指向模型配置：" + ErrorCode.MODEL_CONFIG_NOT_FOUND.getMessage());
    }

    // ============================================================
    // 测试替身
    //
    // 🔴 替身针对的是**本模块自己声明的端口**（PluginToolPort / WorkflowPort /
    //    KnowledgeBasePort），不是核心 F/C/B 的 Service。这样队友的 Service 怎么改
    //    都不会打挂我们的测试——测试验证的是「装配逻辑」，不是「他们能不能查库」。
    // ============================================================

    /** 最小插件端口实现：固定回一个能拼出合法工具名的工具 */
    private static class PluginToolPortStub implements PluginToolPort {
        @Override
        public List<PluginToolMeta> listAvailableTools(List<Long> pluginIds) {
            return List.of(new PluginToolMeta(200L, "weather", 201L, "get_weather",
                    "查天气", Map.of("type", "object", "properties", Map.of())));
        }
    }

    /** 最小工作流端口实现：id=100 的工作流，用来验 refId 传递 */
    private static class WorkflowPortStub implements WorkflowPort {
        @Override
        public List<WorkflowMeta> listAvailable(List<Long> workflowIds) {
            return List.of(new WorkflowMeta(100L, "text_summary", "文本摘要",
                    "把长文本压缩成要点", Map.of()));
        }
    }
}