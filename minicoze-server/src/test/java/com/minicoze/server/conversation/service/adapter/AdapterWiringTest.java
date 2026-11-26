package com.minicoze.server.conversation.service.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.model.AgentRuntimeContext;
import com.minicoze.server.common.model.agent.AgentInfo;
import com.minicoze.server.conversation.service.AgentInfoProvider;
import com.minicoze.server.conversation.service.KnowledgeBasePort;
import com.minicoze.server.conversation.service.ModelConnectionProvider;
import com.minicoze.server.conversation.service.PluginToolPort;
import com.minicoze.server.conversation.service.WorkflowPort;
import com.minicoze.server.conversation.service.impl.AgentConfigServiceImpl;
import com.minicoze.server.plugin.dto.CreatePluginRequestDTO;
import com.minicoze.server.plugin.dto.CreatePluginToolRequestDTO;
import com.minicoze.server.plugin.dto.TestToolRequestDTO;
import com.minicoze.server.plugin.service.PluginService;
import com.minicoze.server.plugin.vo.PluginDetailVO;
import com.minicoze.server.plugin.vo.PluginVO;
import com.minicoze.server.plugin.vo.ToolInvokeVO;
import com.minicoze.server.workflow.dto.CreateWorkflowRequestDTO;
import com.minicoze.server.workflow.dto.UpdateWorkflowRequestDTO;
import com.minicoze.server.workflow.service.WorkflowService;
import com.minicoze.server.workflow.vo.WorkflowDetailVO;
import com.minicoze.server.workflow.vo.WorkflowVO;

/**
 * 联调装配测试：真实适配器 + 真实 {@code AgentConfigServiceImpl}，
 * 只把核心 F/C 的 Service 换成桩。验证「队友代码 → 端口 → 装配 → 下发给 Python 的
 * 工具清单」整条链路能通。
 *
 * 为什么不用 {@code @SpringBootTest}：会触发 Flyway + Hikari，本机 PG 凭据
 * 与 CI 不一致时直接挂（见 {@code AgentTraceQueryServiceTest} 的注释）。
 * 这里只需要 Bean 装配正确，手工 new 出来同样能验，且不依赖任何外部状态。
 *
 * 本类钉死的是跨模块硬契约，改一个字符 Python 侧就 404：
 * - 插件工具名 {@code {pluginCode}__{toolCode}}
 *    工作流工具名 {@code __workflow__{code}}
 * - {@code refId}：插件必须是 pluginId（invoke 路径要它，无法从工具名推导）
 */
class AdapterWiringTest {

    /** 本次运行的 Agent id，下发给 Python 当工具流水归属列 */
    private static final Long AGENT_ID = 1001L;

    private static final ObjectMapper MAPPER = new ObjectMapper();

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

    // ---- 桩：只实现被测路径用到的方法 ----

    private static PluginService pluginServiceStub() {
        return new PluginService() {
            @Override
            public List<Map<String, Object>> getToolsByPluginIds(List<Long> pluginIds) {
                Map<String, Object> row = new HashMap<>();
                row.put("pluginId", 501L);
                row.put("pluginCode", "weather");
                row.put("pluginName", "天气插件");
                row.put("toolId", 9001L);
                row.put("toolCode", "get_weather");
                row.put("toolName", "查天气");
                row.put("description", "查询指定城市的天气");
                // 这里刻意仍给 JsonNode：核心 F 自 10-27 起会转成 Map，
                //    但装配测试要验的是「即使上游给的是 JsonNode，适配器也不炸」，
                //    即兜底分支确实接得住。正常路径由 AdapterTest 的 Map 用例覆盖。
                row.put("parameters", MAPPER.createObjectNode()
                        .put("type", "object")
                        .set("properties", MAPPER.createObjectNode()
                                .set("city", MAPPER.createObjectNode().put("type", "string"))));
                return List.of(row);
            }

            @Override
            public PluginDetailVO createPlugin(CreatePluginRequestDTO request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void deletePlugin(String pluginId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public PluginDetailVO updatePlugin(String pluginId,
                    com.minicoze.server.plugin.dto.UpdatePluginRequestDTO request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public PluginDetailVO updatePluginStatus(String pluginId, String status) {
                throw new UnsupportedOperationException();
            }

            @Override
            public PluginDetailVO updateTool(String pluginId, String toolId,
                    com.minicoze.server.plugin.dto.UpdatePluginToolRequestDTO request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public PluginDetailVO updateToolStatus(String pluginId, String toolId, String status) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void deleteTool(String pluginId, String toolId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<PluginVO> listPlugins(String keyword) {
                throw new UnsupportedOperationException();
            }

            @Override
            public PluginDetailVO getPluginDetail(String pluginId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public PluginDetailVO addTool(String pluginId, CreatePluginToolRequestDTO request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Map<String, Object> testTool(String pluginId, String toolId,
                    TestToolRequestDTO request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ToolInvokeVO invokeTool(String pluginId, String toolCode,
                    com.fasterxml.jackson.databind.JsonNode args,
                    String traceId, String toolCallId, String agentId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Long getPluginIdByCode(String pluginCode) {
                throw new UnsupportedOperationException();
            }

            @Override
            public String getToolCodeByPluginAndCode(Long pluginId, String toolCode,
                    String fullToolCode) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Long getPluginIdByToolCode(String toolCode) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static WorkflowService workflowServiceStub() {
        return new WorkflowService() {
            @Override
            public List<Map<String, Object>> getWorkflowsByIds(List<Long> workflowIds) {
                Map<String, Object> row = new HashMap<>();
                row.put("id", 601L);
                row.put("code", "approve_flow");
                row.put("name", "审批流");
                // 故意不给 description：验装配侧兜底成 name
                row.put("description", null);
                return List.of(row);
            }

            @Override
            public WorkflowDetailVO getWorkflowDetail(String workflowId) {
                // 适配器不该调到这儿：核心 C 的批量接口已在 SQL 层过滤 status。
                //    做成抛错，任何「又回去补查」的回归都会在装配测试里立刻暴露。
                throw new AssertionError("适配器不该为判断可用性回查 getWorkflowDetail，id=" + workflowId);
            }

            @Override
            public WorkflowDetailVO createWorkflow(CreateWorkflowRequestDTO request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<WorkflowVO> listWorkflows() {
                throw new UnsupportedOperationException();
            }

            @Override
            public WorkflowDetailVO updateWorkflow(String workflowId,
                    UpdateWorkflowRequestDTO request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void deleteWorkflow(String workflowId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Map<String, Object> runWorkflow(String workflowId,
                    com.fasterxml.jackson.databind.JsonNode inputParams,
                    String traceId, String toolCallId, String agentId) {
                // 返回类型随核心 C 的 B3 修复一起改成 Map（原 String）：
                //    核心 C 现在返回 {runId, success, result}，本桩只用于装配验证，
                //    不关心内容，抛异常表示「本用例不该走到执行路径」。
                throw new UnsupportedOperationException();
            }
        };
    }

    private static AgentConfigServiceImpl serviceWithRealAdapters() {
        // 真实适配器：装的就是要验的那两个类
        PluginToolPort pluginPort = new PluginToolAdapter(pluginServiceStub(), MAPPER);
        WorkflowPort workflowPort = new WorkflowAdapter(workflowServiceStub(), MAPPER);

        return new AgentConfigServiceImpl(
                providerOf((AgentInfoProvider) null),
                providerOf((ModelConnectionProvider) id -> null),
                providerOf(pluginPort),
                providerOf(workflowPort),
                providerOf((KnowledgeBasePort) null),   // 知识库表未落地
                Runnable::run);
    }

    /** 13 字段：versionId, systemPrompt, modelConfigId, provider, modelName, temperature,
     *  topP, maxTokens, historyTurns, workflows, kbs, plugins, createdBy */
    private static AgentInfo agentWith(List<Long> workflows, List<Long> kbs, List<Long> plugins) {
        return new AgentInfo(7L, "你是助手", null, "deepseek", "deepseek-chat", 0.5, 0.9,
                4096, null, workflows, kbs, plugins, 99L);
    }

    // ---- 端到端装配 ----

    @Test
    @DisplayName("插件 + 工作流同时接入：工具清单非空，工具名与 refId 符合跨模块契约")
    void bothAdaptersProduceTools() {
        AgentConfigServiceImpl service = serviceWithRealAdapters();

        AgentRuntimeContext ctx = service.buildContext(
                agentWith(List.of(601L), List.of(), List.of(501L)),
                List.of(), "你好", Map.of(), 1001L, 8888L, AGENT_ID);

        List<AgentRuntimeContext.AgentTool> tools = ctx.tools();
        assertEquals(2, tools.size(), "应产出 1 个插件工具 + 1 个工作流工具，实际: " + tools);

        // ---- 插件工具 ----
        AgentRuntimeContext.AgentTool pluginTool = tools.stream()
                .filter(t -> t.name().startsWith("weather"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("没有插件工具，实际: " + tools));

        // 工具名编码：{pluginCode}__{toolCode}
        assertEquals("weather__get_weather", pluginTool.name());
        assertEquals("查询指定城市的天气", pluginTool.description());
        // refId 必须是 pluginId：invoke 路径 /tools/{pluginId}/{toolCode}/invoke 要它
        assertEquals(501L, pluginTool.refId(), "插件 refId 必须是 pluginId，不是 toolId");
        // parameters 必须是已解析的 Map：上游给 JsonNode 时由兜底分支转好
        assertEquals("object", pluginTool.parameters().get("type"));
        assertNotNull(pluginTool.parameters().get("properties"),
                "parameters 里的 properties 必须被解析出来，否则模型不知道传什么");

        // ---- 工作流工具 ----
        AgentRuntimeContext.AgentTool wfTool = tools.stream()
                .filter(t -> t.name().startsWith("__workflow__"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("没有工作流工具，实际: " + tools));

        // 工作流工具名：__workflow__{code}
        assertEquals("__workflow__approve_flow", wfTool.name());
        // description 为 null 时兜底成 name
        assertEquals("审批流", wfTool.description(), "工作流 description 空时应兜底成 name");
        // refId 必须是 workflow.id
        assertEquals(601L, wfTool.refId());
        assertEquals("object", wfTool.parameters().get("type"));
    }

    @Test
    @DisplayName("只绑插件：工作流那路降级为空，插件工具照常产出")
    void pluginOnlyStillWorks() {
        AgentConfigServiceImpl service = serviceWithRealAdapters();

        AgentRuntimeContext ctx = service.buildContext(
                agentWith(List.of(), List.of(), List.of(501L)),
                List.of(), "你好", Map.of(), 1001L, 8888L, AGENT_ID);

        assertEquals(1, ctx.tools().size());
        assertEquals("weather__get_weather", ctx.tools().get(0).name());
    }

    @Test
    @DisplayName("只绑工作流：插件那路降级为空，工作流工具照常产出")
    void workflowOnlyStillWorks() {
        AgentConfigServiceImpl service = serviceWithRealAdapters();

        AgentRuntimeContext ctx = service.buildContext(
                agentWith(List.of(601L), List.of(), List.of()),
                List.of(), "你好", Map.of(), 1001L, 8888L, AGENT_ID);

        assertEquals(1, ctx.tools().size());
        assertEquals("__workflow__approve_flow", ctx.tools().get(0).name());
    }

    @Test
    @DisplayName("知识库未落地：knowledgeEnabled 必须为 false，不能暴露检索工具")
    void knowledgeDisabledWhenNoBases() {
        AgentConfigServiceImpl service = serviceWithRealAdapters();

        AgentRuntimeContext ctx = service.buildContext(
                agentWith(List.of(601L), List.of(777L), List.of(501L)),
                List.of(), "你好", Map.of(), 1001L, 8888L, AGENT_ID);

        assertEquals(Boolean.FALSE, ctx.agentConfig().extra().get("knowledgeEnabled"),
                "knowledge_base 表不存在，绝不能下发 knowledgeEnabled=true");
        assertTrue(ctx.tools().stream().noneMatch(t -> "knowledge_search".equals(t.name())),
                "知识库未接入时不应出现检索工具");
    }

    @Test
    @DisplayName("什么都没绑：工具为空、extra 里 knowledgeEnabled=false，不报错")
    void noBindingsProducesEmptyTools() {
        AgentConfigServiceImpl service = serviceWithRealAdapters();

        AgentRuntimeContext ctx = service.buildContext(
                agentWith(List.of(), List.of(), List.of()),
                List.of(), "你好", Map.of(), 1001L, 8888L, AGENT_ID);

        assertTrue(ctx.tools().isEmpty());
        assertEquals(Boolean.FALSE, ctx.agentConfig().extra().get("knowledgeEnabled"));
    }
}
