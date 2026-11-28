package com.minicoze.server.conversation.service.adapter;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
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
 * 重点防三类回归：
 * - parameters 的类型责任在核心 F：自 10-27 起核心 F 的
 *   {@code getToolsByPluginIds} 用 {@code toParametersMap()} 把 {@code JsonNode}
 *   转成 {@code Map} 再返回，适配器只做映射。仍保留 {@code JsonNode} 兜底分支
 *   （核心 F 回退时不炸对话），但**不再对 String 做二次解析**——拒绝无脑解析。
 * - 空入参不能退化成查全量：null / 空列表必须直接返回空，
 *   否则没绑插件的 Agent 会拿到全公司工具。
 * - 工作流的 status 不该由适配器再判一次：核心 C 的
 *   {@code getWorkflowsByIds} 已在 SQL 层 {@code eq(status,"active")} +
 *   {@code isNull(deletedAt)}，出口只有可用工作流。适配器若再逐条
 *   {@code getWorkflowDetail} 补查，既是 N 次多余查询，也把对方的
 *   「哪些状态算可用」这条业务规则抄了一份（正是 docs/18 §7.3 要防的重复定义）。
 */
class AdapterTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    // ---- PluginToolAdapter ----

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
            public void deletePlugin(String pluginId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public com.minicoze.server.plugin.vo.PluginDetailVO updatePlugin(String pluginId,
                    com.minicoze.server.plugin.dto.UpdatePluginRequestDTO request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public com.minicoze.server.plugin.vo.PluginDetailVO updatePluginStatus(String pluginId,
                    String status) {
                throw new UnsupportedOperationException();
            }

            @Override
            public com.minicoze.server.plugin.vo.PluginDetailVO updateTool(String pluginId, String toolId,
                    com.minicoze.server.plugin.dto.UpdatePluginToolRequestDTO request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public com.minicoze.server.plugin.vo.PluginDetailVO updateToolStatus(String pluginId,
                    String toolId, String status) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void deleteTool(String pluginId, String toolId) {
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

    /** 造一行核心 F 的返回形态：parameters 是 Map（核心 F 自 10-27 起已转好） */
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
    @DisplayName("插件：核心 F 给 Map 时原样映射，嵌套结构保持可读")
    void pluginParametersMapPassThrough() {
        Map<String, Object> schema = new HashMap<>();
        schema.put("type", "object");
        schema.put("properties", Map.of("city", Map.of("type", "string")));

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

        assertNotNull(meta.parameters());
        Object citySchema = ((Map<?, ?>) meta.parameters().get("properties")).get("city");
        assertTrue(citySchema instanceof Map<?, ?>,
                "parameters 内部嵌套结构必须保持 Map，实际: "
                        + (citySchema == null ? "null" : citySchema.getClass().getName()));
        assertEquals("string", ((Map<?, ?>) citySchema).get("type"));
    }

    @Test
    @DisplayName("插件：核心 F 若回退成 JsonNode，适配器兜底转换不炸")
    void pluginParametersJsonNodeFallback() {
        // 兜底路径：核心 F 的 toParametersMap 若失效（回退/被绕过），这里必须仍能转
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");
        schema.putObject("properties").putObject("city").put("type", "string");

        PluginToolAdapter adapter = new PluginToolAdapter(
                pluginServiceReturning(List.of(
                        pluginRow(2L, "weather", 12L, "get_forecast", schema))),
                MAPPER);

        List<PluginToolMeta> result = adapter.listAvailableTools(List.of(2L));

        assertEquals(1, result.size());
        Object citySchema =
                ((Map<?, ?>) result.get(0).parameters().get("properties")).get("city");
        assertTrue(citySchema instanceof Map<?, ?>,
                "兜底后也必须转成 Map，实际: "
                        + (citySchema == null ? "null" : citySchema.getClass().getName()));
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
    @DisplayName("插件：parameters 是字符串属契约破坏，给空 schema 而不是猜着解析")
    void pluginParametersStringTreatedAsBrokenContract() {
        // parameters 的语义是 JSON 对象。出现字符串说明上游没按契约转 Map，
        // 此时静默解析成 schema 会掩盖问题；正确做法是兜底空 schema + 记 warn。
        PluginToolAdapter adapter = new PluginToolAdapter(
                pluginServiceReturning(List.of(
                        pluginRow(1L, "p", 1L, "t", "{\"type\":\"object\",\"properties\":{}}"))),
                MAPPER);

        List<PluginToolMeta> result = adapter.listAvailableTools(List.of(1L));

        assertEquals(1, result.size());
        // 空 schema 也是合法 schema：type=object + 空 properties
        assertEquals("object", result.get(0).parameters().get("type"));
        assertEquals(Map.of(), result.get(0).parameters().get("properties"));
    }

    // ---- WorkflowAdapter ----

    /**
     * 工作流服务桩。
     *
     * {@code getWorkflowDetail} 刻意做成「一被调用就抛异常」：核心 C 的
     * {@code getWorkflowsByIds} 已在 SQL 层过滤 status 与软删，适配器**不该**
     * 再逐条补查。这样任何回归（有人把补查逻辑加回来）都会立刻把测试打红。
     *
     * @param batchRows getWorkflowsByIds 的返回
     */
    private static WorkflowService workflowService(List<Map<String, Object>> batchRows) {
        return new WorkflowService() {
            @Override
            public List<Map<String, Object>> getWorkflowsByIds(List<Long> workflowIds) {
                return batchRows;
            }

            @Override
            public WorkflowDetailVO getWorkflowDetail(String workflowId) {
                throw new AssertionError(
                        "适配器不该再逐条补查 getWorkflowDetail：核心 C 的批量接口已过滤 status，"
                                + "重复校验既是 N 次多余查询，也把对方的状态规则抄了一份。id="
                                + workflowId);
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

    private static Map<String, Object> workflowRow(Long id, String code) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", id);
        map.put("code", code);
        map.put("name", "wf-" + id);
        map.put("description", "desc");
        return map;
    }

    @Test
    @DisplayName("工作流：批量结果原样下发，不再逐条补查 status")
    void workflowTrustsBatchResultWithoutStatusCheck() {
        WorkflowAdapter adapter = new WorkflowAdapter(
                workflowService(List.of(workflowRow(1L, "c1"), workflowRow(2L, "c2"),
                        workflowRow(3L, "c3"))),
                MAPPER);

        List<WorkflowMeta> result = adapter.listAvailable(List.of(1L, 2L, 3L));

        // 三条全下发：核心 C 已保证返回的都是 active 且未软删，
        //    适配器的职责是「映射」，不是「再判一次可用」。
        //    若这里仍断言 1 条，说明补查逻辑又回来了（getWorkflowDetail 会抛 AssertionError）。
        assertEquals(3, result.size(), "核心 C 已过滤，适配器应原样映射三条");
        assertEquals(List.of(1L, 2L, 3L),
                result.stream().map(WorkflowMeta::id).toList());
    }

    @Test
    @DisplayName("工作流：不得为判断可用性而回查 getWorkflowDetail")
    void workflowMustNotCallDetailForStatus() {
        WorkflowAdapter adapter = new WorkflowAdapter(
                workflowService(List.of(workflowRow(9L, "c9"))), MAPPER);

        // 桩里 getWorkflowDetail 直接抛 AssertionError，走到就红
        List<WorkflowMeta> result = assertDoesNotThrow(
                () -> adapter.listAvailable(List.of(9L)));

        assertEquals(1, result.size());
        assertEquals(9L, result.get(0).id());
    }

    @Test
    @DisplayName("工作流：Q3 未关闭，parameters 必须是空 schema 而不是 null")
    void workflowParametersEmptySchema() {
        WorkflowAdapter adapter = new WorkflowAdapter(
                workflowService(List.of(workflowRow(1L, "c1"))),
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
                workflowService(List.of(workflowRow(1L, "c1"))),
                MAPPER);

        assertTrue(adapter.listAvailable(null).isEmpty());
        assertTrue(adapter.listAvailable(List.of()).isEmpty());
    }

    @Test
    @DisplayName("工作流：缺 code 的条目被跳过")
    void workflowMissingCodeSkipped() {
        Map<String, Object> noCode = workflowRow(1L, null);
        WorkflowAdapter adapter = new WorkflowAdapter(
                workflowService(List.of(noCode)), MAPPER);

        assertTrue(adapter.listAvailable(List.of(1L)).isEmpty());
    }

    @Test
    @DisplayName("工作流：description 为空时保留 null，由装配侧兜底成 name")
    void workflowNullDescriptionKept() {
        Map<String, Object> row = workflowRow(1L, "c1");
        row.put("description", null);

        WorkflowAdapter adapter = new WorkflowAdapter(
                workflowService(List.of(row)), MAPPER);

        WorkflowMeta meta = adapter.listAvailable(List.of(1L)).get(0);
        assertNull(meta.description(), "兜底责任在 AgentConfigServiceImpl#buildTools");
        assertEquals("wf-1", meta.name());
    }
}
