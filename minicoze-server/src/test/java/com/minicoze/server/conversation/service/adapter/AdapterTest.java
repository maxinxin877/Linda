package com.minicoze.server.conversation.service.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.common.model.agent.PluginToolMeta;
import com.minicoze.server.common.model.agent.WorkflowMeta;
import com.minicoze.server.plugin.service.PluginService;
import com.minicoze.server.workflow.service.WorkflowService;
import com.minicoze.server.workflow.vo.WorkflowDetailVO;

/**
 * 适配器测试：只验「跨模块翻译」这一段，不碰数据库、不起 Spring 容器。
 *
 * <p>🔴 重点防三类回归：
 * <ol>
 *   <li><b>parameters 的 JsonNode → Map</b>：核心 F 的 {@code getToolsByPluginIds}
 *       返回的 map 里 parameters 实际是 JsonNode（实体 JsonNode 化了）。不转就
 *       ClassCastException，且只在真调模型时才炸——最难排查的那种。</li>
 *   <li><b>空入参不能退化成查全量</b>：null / 空列表必须直接返回空，
 *       否则没绑插件的 Agent 会拿到全公司工具。</li>
 *   <li><b>工作流的 status 过滤</b>：{@code getWorkflowsByIds} 不返回 status，
 *       必须走 {@code getWorkflowDetail} 补齐；draft / disabled 一律不下发。</li>
 * </ol>
 */
class AdapterTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    // ============================================================
    // PluginToolAdapter
    // ============================================================

    /** 只实现被测方法，其余方法被调到就直接抛，避免测试隐式依赖别的接口 */
    private static PluginService pluginServiceReturning(List<Map<String, Object>> rows) {
        return new PluginService() {
            @Override
            public List<Map<String, Object>> getToolsByPluginIds(List<Long> pluginIds) {
                return rows;
            }

            @Override
            public com.minicoze.server.plugin.vo.PluginDetailVO createPlugin(
                    com.minicoze.server.plugin.dto.CreatePluginRequestDTO request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<com.minicoze.server.plugin.vo.PluginVO> listPlugins(String keyword) {
                throw new UnsupportedOperationException();
            }

            @Override
            public com.minicoze.server.plugin.vo.PluginDetailVO getPluginDetail(String pluginId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public com.minicoze.server.plugin.vo.PluginDetailVO addTool(
                    String pluginId,
                    com.minicoze.server.plugin.dto.CreatePluginToolRequestDTO request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Map<String, Object> testTool(String pluginId, String toolId,
                    com.minicoze.server.plugin.dto.TestToolRequestDTO request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public com.minicoze.server.plugin.vo.ToolInvokeVO invokeTool(
                    String pluginId, String toolCode,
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

    /** 造一行核心 F 的真实返回形态：parameters 是 JsonNode，不是 Map */
    private static Map<String, Object> pluginRow(Long pluginId, String pluginCode,
                                                 Long toolId, String toolCode,
                                                 Object parameters) {
        Map<String, Object> map = new HashMap<>();
        map.put("pluginId", pluginId);
        map.put("pluginCode", pluginCode);
        map.put("pluginName", "天气插件");
        map.put("toolId", toolId);
        map.put("toolCode", toolCode);
        map.put("toolName", "查天气");
        map.put("description", "查询指定城市天气");
        map.put("parameters", parameters);
        return map;
    }

    @Test
    @DisplayName("插件：parameters 是 JsonNode 时必须转成 Map（不转就 ClassCastException）")
    void pluginParametersJsonNodeConvertedToMap() {
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        props.putObject("city").put("type", "string");

        PluginToolAdapter adapter = new PluginToolAdapter(
                pluginServiceReturning(List.of(
                        pluginRow(1L, "weather", 11L, "get_weather", schema))),
                MAPPER);

        List<PluginToolMeta> result = adapter.listAvailableTools(List.of(1L));

        assertEquals(1, result.size());
        PluginToolMeta meta = result.get(0);
        assertEquals(1L, meta.pluginId());
        assertEquals("weather", meta.pluginCode());
        assertEquals(11L, meta.toolId());
        assertEquals("get_weather", meta.toolCode());

        // 🔴 核心断言：拿到的是 Map 而不是 JsonNode
        assertNotNull(meta.parameters());
        Object citySchema = ((Map<?, ?>) meta.parameters().get("properties")).get("city");
        assertTrue(citySchema instanceof Map<?, ?>,
                "parameters 内部嵌套结构也必须被完全解析为 Map，实际: "
                        + (citySchema == null ? "null" : citySchema.getClass().getName()));
        assertEquals("string", ((Map<?, ?>) citySchema).get("type"));
    }

    @Test
    @DisplayName("插件：parameters 为空/null 时给空 schema，不能给 null")
    void pluginEmptyParametersFallsBackToEmptySchema() {
        PluginToolAdapter adapter = new PluginToolAdapter(
                pluginServiceReturning(List.of(
                        pluginRow(1L, "p1", 11L, "t1", null),
                        pluginRow(2L, "p2", 12L, "t2", MAPPER.createObjectNode()))),
                MAPPER);

        List<PluginToolMeta> result = adapter.listAvailableTools(List.of(1L, 2L));

        assertEquals(2, result.size());
        for (PluginToolMeta meta : result) {
            assertEquals("object", meta.parameters().get("type"));
            assertNotNull(meta.parameters().get("properties"));
        }
    }

    @Test
    @DisplayName("插件：缺 pluginCode 或 pluginId 的条目被跳过，不能拼出 null__xxx")
    void pluginMissingKeyFieldsSkipped() {
        Map<String, Object> noCode = pluginRow(1L, null, 11L, "t1", null);
        Map<String, Object> noPluginId = pluginRow(null, "p2", 12L, "t2", null);
        Map<String, Object> ok = pluginRow(3L, "p3", 13L, "t3", null);

        PluginToolAdapter adapter = new PluginToolAdapter(
                pluginServiceReturning(List.of(noCode, noPluginId, ok)), MAPPER);

        List<PluginToolMeta> result = adapter.listAvailableTools(List.of(1L, 2L, 3L));

        assertEquals(1, result.size());
        assertEquals("p3", result.get(0).pluginCode());
    }

    @Test
    @DisplayName("插件：入参 null / 空列表直接返回空，绝不能退化成查全量")
    void pluginEmptyIdsReturnEmptyWithoutQuery() {
        PluginToolAdapter adapter = new PluginToolAdapter(
                // 若真被调到就返回一行，测试会因此失败——正好证明「没有退化查全量」
                pluginServiceReturning(List.of(pluginRow(1L, "p", 1L, "t", null))),
                MAPPER);

        assertTrue(adapter.listAvailableTools(null).isEmpty());
        assertTrue(adapter.listAvailableTools(List.of()).isEmpty());
    }

    @Test
    @DisplayName("插件：对方返回 null 或空列表时给空结果，不抛异常")
    void pluginNullRowsHandled() {
        assertTrue(new PluginToolAdapter(pluginServiceReturning(null), MAPPER)
                .listAvailableTools(List.of(1L)).isEmpty());
        assertTrue(new PluginToolAdapter(pluginServiceReturning(List.of()), MAPPER)
                .listAvailableTools(List.of(1L)).isEmpty());
    }

    @Test
    @DisplayName("插件：parameters 是转义过的 JSON 字符串时要二次解析，不能原样给模型")
    void pluginParametersJsonStringParsed() {
        PluginToolAdapter adapter = new PluginToolAdapter(
                pluginServiceReturning(List.of(
                        pluginRow(1L, "p", 1L, "t", "{\"type\":\"object\",\"properties\":{}}"))),
                MAPPER);

        List<PluginToolMeta> result = adapter.listAvailableTools(List.of(1L));

        assertEquals(1, result.size());
        assertEquals("object", result.get(0).parameters().get("type"));
    }

    // ============================================================
    // WorkflowAdapter
    // ============================================================

    /**
     * @param batchRows    getWorkflowsByIds 的返回（不含 status）
     * @param statusById   补查 getWorkflowDetail 时各 id 的 status；缺键则模拟查询异常
     */
    private static WorkflowService workflowService(
            List<Map<String, Object>> batchRows, Map<Long, String> statusById) {
        return new WorkflowService() {
            @Override
            public List<Map<String, Object>> getWorkflowsByIds(List<Long> workflowIds) {
                return batchRows;
            }

            @Override
            public WorkflowDetailVO getWorkflowDetail(String workflowId) {
                Long id = Long.valueOf(workflowId);
                String status = statusById.get(id);
                if (status == null) {
                    throw new IllegalStateException("模拟查不到详情 id=" + id);
                }
                return new WorkflowDetailVO(id, "wf-" + id, "code-" + id, "desc",
                        null, status, null, null);
            }

            @Override
            public com.minicoze.server.workflow.vo.WorkflowDetailVO createWorkflow(
                    com.minicoze.server.workflow.dto.CreateWorkflowRequestDTO request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<com.minicoze.server.workflow.vo.WorkflowVO> listWorkflows() {
                throw new UnsupportedOperationException();
            }

            @Override
            public com.minicoze.server.workflow.vo.WorkflowDetailVO updateWorkflow(
                    String workflowId,
                    com.minicoze.server.workflow.dto.UpdateWorkflowRequestDTO request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void deleteWorkflow(String workflowId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public String runWorkflow(String workflowId,
                    com.fasterxml.jackson.databind.JsonNode inputParams,
                    String traceId, String toolCallId, String agentId) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static Map<String, Object> workflowRow(Long id, String code) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", id);
        map.put("code", code);
        map.put("name", "wf-" + id);
        map.put("description", "desc");
        return map;
    }

    @Test
    @DisplayName("工作流：批量结果无 status，靠 getWorkflowDetail 补齐；draft/disabled 不下发")
    void workflowStatusFilteredViaDetail() {
        WorkflowAdapter adapter = new WorkflowAdapter(
                workflowService(
                        List.of(workflowRow(1L, "c1"), workflowRow(2L, "c2"),
                                workflowRow(3L, "c3")),
                        Map.of(1L, "active", 2L, "draft", 3L, "disabled")),
                MAPPER);

        List<WorkflowMeta> result = adapter.listAvailable(List.of(1L, 2L, 3L));

        assertEquals(1, result.size(), "只有 active 的工作流可以下发");
        assertEquals(1L, result.get(0).id());
        assertEquals("c1", result.get(0).code());
    }

    @Test
    @DisplayName("工作流：补查状态失败按不可用处理，不能下发跑不起来的")
    void workflowStatusUnknownTreatedUnavailable() {
        WorkflowAdapter adapter = new WorkflowAdapter(
                workflowService(List.of(workflowRow(9L, "c9")), Map.of()), MAPPER);

        assertTrue(adapter.listAvailable(List.of(9L)).isEmpty());
    }

    @Test
    @DisplayName("工作流：批量结果自带 status 时走快路径，不再逐条补查")
    void workflowStatusFromBatchPreferred() {
        Map<String, Object> withStatus = workflowRow(1L, "c1");
        withStatus.put("status", "active");

        // statusById 给空 map：若真去补查就会抛异常 → 返回空 → 测试失败
        WorkflowAdapter adapter = new WorkflowAdapter(
                workflowService(List.of(withStatus), Map.of()), MAPPER);

        List<WorkflowMeta> result = adapter.listAvailable(List.of(1L));

        assertEquals(1, result.size());
        assertEquals("c1", result.get(0).code());
    }

    @Test
    @DisplayName("工作流：Q3 未关闭，parameters 必须是空 schema 而不是 null")
    void workflowParametersEmptySchema() {
        WorkflowAdapter adapter = new WorkflowAdapter(
                workflowService(List.of(workflowRow(1L, "c1")), Map.of(1L, "active")),
                MAPPER);

        WorkflowMeta meta = adapter.listAvailable(List.of(1L)).get(0);

        assertNotNull(meta.parameters());
        assertEquals("object", meta.parameters().get("type"));
        assertNotNull(meta.parameters().get("properties"));
    }

    @Test
    @DisplayName("工作流：入参 null / 空列表直接返回空，不查全量")
    void workflowEmptyIdsReturnEmpty() {
        WorkflowAdapter adapter = new WorkflowAdapter(
                workflowService(List.of(workflowRow(1L, "c1")), Map.of(1L, "active")),
                MAPPER);

        assertTrue(adapter.listAvailable(null).isEmpty());
        assertTrue(adapter.listAvailable(List.of()).isEmpty());
    }

    @Test
    @DisplayName("工作流：缺 code 的条目被跳过")
    void workflowMissingCodeSkipped() {
        Map<String, Object> noCode = workflowRow(1L, null);
        WorkflowAdapter adapter = new WorkflowAdapter(
                workflowService(List.of(noCode), Map.of(1L, "active")), MAPPER);

        assertTrue(adapter.listAvailable(List.of(1L)).isEmpty());
    }

    @Test
    @DisplayName("工作流：description 为空时保留 null，由装配侧兜底成 name")
    void workflowNullDescriptionKept() {
        Map<String, Object> row = workflowRow(1L, "c1");
        row.put("description", null);

        WorkflowAdapter adapter = new WorkflowAdapter(
                workflowService(List.of(row), Map.of(1L, "active")), MAPPER);

        WorkflowMeta meta = adapter.listAvailable(List.of(1L)).get(0);
        assertNull(meta.description(), "兜底责任在 AgentConfigServiceImpl#buildTools");
        assertEquals("wf-1", meta.name());
    }
}