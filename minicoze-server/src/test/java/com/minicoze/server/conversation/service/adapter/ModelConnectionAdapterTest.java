package com.minicoze.server.conversation.service.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.model.agent.AgentInfo;
import com.minicoze.server.common.model.agent.AgentMetaBundle;
import com.minicoze.server.conversation.service.AgentInfoProvider;
import com.minicoze.server.conversation.service.KnowledgeBasePort;
import com.minicoze.server.conversation.service.ModelConnectionProvider;
import com.minicoze.server.conversation.service.PluginToolPort;
import com.minicoze.server.conversation.service.WorkflowPort;
import com.minicoze.server.conversation.service.impl.AgentConfigServiceImpl;
import com.minicoze.server.modelmanagement.service.ModelGatewayService;
import com.minicoze.server.modelmanagement.vo.ModelCredentialsVO;

/**
 * 模型连接联调测试：真实 {@link ModelConnectionAdapter} + 真实
 * {@code AgentConfigServiceImpl}，只把基础 D 的 {@link ModelGatewayService} 换成桩。
 *
 * 验证的是「基础 D 给凭据 → 适配器转格式 → 核心 E 装进 AgentConfig → 下发 Python」
 * 这条链，重点是语义边界而不是数据搬运。
 *
 * 不用 {@code @SpringBootTest} 的理由同 {@code AdapterWiringTest}：
 * 会触发 Flyway + Hikari，依赖本机 PG。
 *
 * 本类钉死的三件事：
 * - 基础 D 的业务异常必须原样上抛，不能被适配器 catch 成 null——
 *   否则「模型停用(44007)」会被上层统一改写成「不存在(40401)」，用户看不出真相；
 * - {@code modelConfigId == null} 返回 null 而不是抛异常：
 *   草稿态 Agent 没配模型是合法的，不是错误；
 * - apiKey 原样透传且不出现在日志参数里（本类只验透传，日志靠 code review）。
 */
class ModelConnectionAdapterTest {

    /** 本次运行的 Agent id，下发给 Python 当工具流水归属列 */
    private static final Long AGENT_ID = 1001L;

    // ============================================================
    // 桩
    // ============================================================

    /**
     * 记录每次调用的 {@code modelConfigId}，并按预设返回 / 抛异常。
     *
     * 用「返回值 or 待抛异常」双通道：要在同一个桩里覆盖正常与错误两条路径。
     */
    private static final class GatewayStub implements ModelGatewayService {

        private final ModelCredentialsVO result;
        private final RuntimeException toThrow;
        private final List<Long> calls = new ArrayList<>();

        private GatewayStub(ModelCredentialsVO result, RuntimeException toThrow) {
            this.result = result;
            this.toThrow = toThrow;
        }

        static GatewayStub returning(ModelCredentialsVO vo) {
            return new GatewayStub(vo, null);
        }

        static GatewayStub throwing(RuntimeException ex) {
            return new GatewayStub(null, ex);
        }

        @Override
        public ModelCredentialsVO credentials(Long modelConfigId) {
            calls.add(modelConfigId);
            if (toThrow != null) {
                throw toThrow;
            }
            return result;
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T value) {
        return new ObjectProvider<T>() {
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

    /**
     * 把适配器的 {@code ObjectProvider} 依赖包一层。
     *
     * 适配器用 ObjectProvider 接收网关，目的是「装配期不触碰加密服务」——
     * 见 {@link ModelConnectionAdapter} 类注释。测试里给个直接返回桩的 provider 即可。
     */
    private static ModelConnectionAdapter adapterWith(ModelGatewayService gateway) {
        return new ModelConnectionAdapter(providerOf(gateway));
    }

    /** 真实 AgentConfigServiceImpl，模型连接走真实适配器 */
    private static AgentConfigServiceImpl serviceWith(ModelGatewayService gateway) {
        ModelConnectionProvider realAdapter = adapterWith(gateway);
        return new AgentConfigServiceImpl(
                providerOf((AgentInfoProvider) null),
                providerOf(realAdapter),
                providerOf((PluginToolPort) null),
                providerOf((WorkflowPort) null),
                providerOf((KnowledgeBasePort) null),
                Runnable::run);
    }

    /** 13 字段：versionId, systemPrompt, modelConfigId, provider, modelName,
     *  temperature, topP, maxTokens, historyTurns, workflows, kbs, plugins, createdBy */
    private static AgentInfo agentInfoUsing(Long modelConfigId) {
        return new AgentInfo(
                7L,
                "你是助手",
                modelConfigId,
                "deepseek",
                null,               // modelName 留空，验「A 不填则用 D 的值兜底」
                0.7,
                null,
                1024,
                10,
                List.of(), List.of(), List.of(),
                null);
    }

    // ============================================================
    // 用例
    // ============================================================

    @Test
    @DisplayName("🔴 基础 D 的凭据必须原样装进 AgentConfig（baseUrl / apiKey / modelName）")
    void credentialsAreWiredIntoAgentConfig() {
        GatewayStub gateway = GatewayStub.returning(new ModelCredentialsVO(
                "1900000000000002001", "deepseek-chat", "chat",
                "https://api.deepseek.com/v1", "sk-real-key-from-D"));

        AgentConfigServiceImpl service = serviceWith(gateway);
        AgentRuntimeContextOf ctx = new AgentRuntimeContextOf(
                service.build(agentInfoUsing(1900000000000002001L), AgentMetaBundle.empty(), AGENT_ID));

        assertEquals("https://api.deepseek.com/v1", ctx.baseUrl(), "baseUrl 应来自基础 D");
        assertEquals("sk-real-key-from-D", ctx.apiKey(), "apiKey 应来自基础 D 解密结果");
        // AgentInfo.modelName 为空 → 必须回退到基础 D 的 modelName
        assertEquals("deepseek-chat", ctx.modelName(),
                "A 侧 modelName 为空时应回退到基础 D 的值");
        assertEquals(1900000000000002001L, ctx.modelId(), "modelConfigId 应原样落进 AgentConfig");
        assertEquals(List.of(1900000000000002001L), gateway.calls, "应只查一次且 id 正确");
    }

    @Test
    @DisplayName("A 侧 modelName 非空时以 A 为准（它要落 agent_trace）")
    void agentModelNameWinsOverGateway() {
        GatewayStub gateway = GatewayStub.returning(new ModelCredentialsVO(
                "1", "model-from-D", "chat", "https://api.example.com/v1", "sk-x"));

        AgentInfo info = new AgentInfo(
                7L, "p", 1L, "deepseek", "model-from-A",
                0.7, null, 1024, 10, List.of(), List.of(), List.of(), null);

        AgentRuntimeContextOf ctx = new AgentRuntimeContextOf(
                serviceWith(gateway).build(info, AgentMetaBundle.empty(), AGENT_ID));

        assertEquals("model-from-A", ctx.modelName(),
                "A 显式给了 modelName 就必须以 A 为准，否则 agent_trace 记的与实际调用不一致");
    }

    @Test
    @DisplayName("🔴 基础 D 的业务异常必须原样上抛，不能吞成 null 改了错误码")
    void businessExceptionFromGatewayPropagates() {
        // 模型已停用 → 基础 D 抛 44007
        BusinessException disabled = new BusinessException(
                ErrorCode.MODEL_STATUS_ILLEGAL, "模型已停用，不参与运行时调用");
        AgentConfigServiceImpl service = serviceWith(GatewayStub.throwing(disabled));

        BusinessException thrown = assertThrows(BusinessException.class,
                () -> service.build(agentInfoUsing(1L), AgentMetaBundle.empty(), AGENT_ID));

        // 原样透传：码不能变成 40401，消息也不能被改写
        assertEquals(ErrorCode.MODEL_STATUS_ILLEGAL.getCode(), thrown.getCode(),
                "必须保留 44007（模型停用），不能被上层改成 40401");
        assertEquals("模型已停用，不参与运行时调用", thrown.getMessage());
        assertSame(disabled, thrown, "应是同一个异常实例，说明中间没人包装或重建");
    }

    @Test
    @DisplayName("🔴 modelConfigId 为 null 返回 null（草稿态合法，不是错误）")
    void nullModelConfigIdYieldsNullWithoutError() {
        GatewayStub gateway = GatewayStub.returning(new ModelCredentialsVO(
                "1", "m", "chat", "u", "k"));

        AgentConfigServiceImpl service = serviceWith(gateway);
        AgentRuntimeContextOf ctx = new AgentRuntimeContextOf(
                service.build(agentInfoUsing(null), AgentMetaBundle.empty(), AGENT_ID));

        assertNull(ctx.baseUrl(), "未关联模型时 baseUrl 应为空");
        assertNull(ctx.apiKey(), "未关联模型时 apiKey 应为空");
        assertTrue(gateway.calls.isEmpty(),
                "id 为空时不该去查基础 D，实际查询了：" + gateway.calls);
    }

    @Test
    @DisplayName("适配器自身对 null id 直接返回 null（不依赖上层判空）")
    void adapterReturnsNullForNullId() {
        GatewayStub gateway = GatewayStub.returning(new ModelCredentialsVO(
                "1", "m", "chat", "u", "k"));

        ModelConnectionAdapter adapter = adapterWith(gateway);

        assertNull(adapter.get(null));
        assertTrue(gateway.calls.isEmpty(), "null id 不该打到基础 D");
    }

    @Test
    @DisplayName("🔴 基础 D 返回 null 凭据：抛 40401，不能 NPE")
    void nullCredentialsThrowsBusinessException() {
        // 契约是「不可用就抛」，但这是跨模块边界：万一对面改成返回 null，
        // 不判空就会在 credentials.modelName() 上 NPE，错误现场离真正原因很远
        ModelConnectionAdapter adapter = adapterWith(GatewayStub.returning(null));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> adapter.get(1L));

        assertEquals(ErrorCode.MODEL_CONFIG_NOT_FOUND.getCode(), ex.getCode(),
                "凭据拿不到应报 40401，与「模型不存在/已停用」同类");
        assertTrue(ex.getMessage().contains("1"),
                "错误信息应带上 modelConfigId：" + ex.getMessage());
    }

    @Test
    @DisplayName("适配器把 VO 转成端口的 ModelConnection，字段不串位")
    void adapterMapsFieldsInOrder() {
        GatewayStub gateway = GatewayStub.returning(new ModelCredentialsVO(
                "1900000000000002001", "qwen-plus", "chat",
                "https://dashscope.aliyuncs.com/compatible-mode/v1", "sk-abc"));

        ModelConnectionProvider.ModelConnection conn =
                adapterWith(gateway).get(1900000000000002001L);

        // record 按位置构造，这里刻意逐个断言，防「baseUrl 与 apiKey 填反」这类低级错
        assertEquals("https://dashscope.aliyuncs.com/compatible-mode/v1", conn.baseUrl());
        assertEquals("qwen-plus", conn.modelName());
        assertEquals("sk-abc", conn.apiKey());
    }

    @Test
    @DisplayName("🔴 基础 D 的网关缺失时必须明确报错，不能伪装成「模型不存在」")
    void missingGatewayFailsLoudly() {
        // 模拟：未配 MODEL_API_KEY_AES_KEY → ApiKeyCryptoServiceImpl 构造失败
        // → ModelGatewayService 没有装配进容器 → ObjectProvider 拿不到
        ModelConnectionAdapter adapter =
                new ModelConnectionAdapter(providerOf((ModelGatewayService) null));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> adapter.get(1900000000000002001L));

        // 关键：不能静默返回 null。返回 null 会被上层解释成「模型不存在」，
        // 把一个明确的配置事故伪装成业务错误，排查方向直接跑偏。
        assertTrue(ex.getMessage().contains("凭据服务不可用"),
                "错误消息要指向真正的原因（凭据服务/密钥配置），实际：" + ex.getMessage());
    }

    /**
     * 把 {@code AgentRuntimeContext.AgentConfig} 的访问包一层，
     * 免得测试里到处写 {@code ctx.agentConfig().xxx()}。
     */
    private record AgentRuntimeContextOf(com.minicoze.server.common.model.AgentRuntimeContext.AgentConfig c) {
        AgentRuntimeContextOf {
            if (c == null) {
                throw new AssertionError("AgentConfig 不该为 null");
            }
        }

        String baseUrl() {
            return c.baseUrl();
        }

        String apiKey() {
            return c.apiKey();
        }

        String modelName() {
            return c.modelName();
        }

        Long modelId() {
            return c.modelId();
        }
    }
}