package com.minicoze.server.workflow.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.model.agent.WorkflowMeta;
import com.minicoze.server.conversation.service.adapter.WorkflowAdapter;
import com.minicoze.server.workflow.entity.WorkflowEntity;
import com.minicoze.server.workflow.mapper.WorkflowMapper;

/**
 * 核心 C → 核心 E 的元数据契约测试。
 *
 * <p>为什么要有它：两侧靠字符串键交接（{@code "inputSchema"}），改键名或漏 put 都不会编译报错，
 * 只会静默退化成空 schema —— 模型照旧不知道传什么参数，而日志里一片正常。
 * 本测试把「真实 WorkflowServiceImpl 组装 Map」和「真实 WorkflowAdapter 读取 Map」串起来跑，
 * 任何一侧的键名/类型改动都会立刻打红。
 *
 * <p>用 mock 只替代 Mapper：Service 与 Adapter 都是真实实例，测的是两者的接缝，不是各自内部。
 */
class WorkflowMetaProjectionTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 造一条工作流实体，只填本契约关心的字段 */
    private static WorkflowEntity entity(Long id, String code, JsonNode inputSchema) {
        WorkflowEntity e = new WorkflowEntity();
        e.setId(id);
        e.setCode(code);
        e.setName("wf-" + id);
        e.setDescription("desc");
        e.setInputSchema(inputSchema);
        e.setStatus("active");
        return e;
    }

    private static WorkflowServiceImpl serviceReturning(WorkflowEntity... entities) {
        WorkflowMapper mapper = mock(WorkflowMapper.class);
        when(mapper.selectList(any())).thenReturn(List.of(entities));
        // 没有发布版本的场景：版本表查回空列表，元数据回落到 workflow.input_schema。
        // 发布过版本时 schema 取版本快照，那条路径由 WorkflowPublishServiceTest 覆盖。
        com.minicoze.server.workflow.mapper.WorkflowVersionMapper versionMapper =
                mock(com.minicoze.server.workflow.mapper.WorkflowVersionMapper.class);
        when(versionMapper.selectList(any())).thenReturn(List.of());
        // 只测元数据投影，运行链路（engine / runMapper）用不到，传 null
        return new WorkflowServiceImpl(mapper, null, null, versionMapper, MAPPER, null, null);
    }

    @Test
    @DisplayName("inputSchema 必须出现在 getWorkflowsByIds 的 Map 里，键名是驼峰")
    void batchMapCarriesInputSchema() throws Exception {
        JsonNode schema = MAPPER.readTree(
                "{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\"}}}");
        WorkflowServiceImpl service = serviceReturning(entity(1L, "c1", schema));

        List<Map<String, Object>> rows = service.getWorkflowsByIds(List.of(1L));

        assertEquals(1, rows.size());
        Map<String, Object> row = rows.get(0);
        // 核心 E 的 WorkflowAdapter#resolveInputSchema 只认 "inputSchema" / "parameters"，
        // 写成 input_schema 不会报错，只会静默退化成空 schema，所以这里必须断言键存在。
        assertTrue(row.containsKey("inputSchema"), "Map 缺少 inputSchema 键：" + row.keySet());
        assertEquals(schema, row.get("inputSchema"));
    }

    @Test
    @DisplayName("端到端：核心 C 的 Map → 核心 E 的 WorkflowAdapter，parameters 不再为空")
    void adapterReceivesSchemaFromService() throws Exception {
        JsonNode schema = MAPPER.readTree(
                "{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\"}}}");
        WorkflowServiceImpl service = serviceReturning(entity(1L, "c1", schema));

        WorkflowMeta meta = new WorkflowAdapter(service, MAPPER).listAvailable(List.of(1L)).get(0);

        assertNotNull(meta.parameters());
        assertEquals("object", meta.parameters().get("type"));
        @SuppressWarnings("unchecked")
        Map<String, Object> props = (Map<String, Object>) meta.parameters().get("properties");
        assertNotNull(props, "properties 丢了，模型仍然不知道传什么参数");
        assertTrue(props.containsKey("text"), "properties 里没有 text：" + props);
    }

    @Test
    @DisplayName("schema 为 null：键仍在，适配器兜底空 schema 而不是崩")
    void nullSchemaStillFallsBackToEmpty() {
        WorkflowServiceImpl service = serviceReturning(entity(1L, "c1", null));

        Map<String, Object> row = service.getWorkflowsByIds(List.of(1L)).get(0);
        assertTrue(row.containsKey("inputSchema"), "null 也要显式给出该键，让契约可见");
        assertEquals(null, row.get("inputSchema"));

        WorkflowMeta meta = new WorkflowAdapter(service, MAPPER).listAvailable(List.of(1L)).get(0);
        assertEquals("object", meta.parameters().get("type"));
        assertNotNull(meta.parameters().get("properties"));
    }

    @Test
    @DisplayName("批量接口：多条工作流的投影都带 inputSchema（防两处投影再次分叉）")
    void batchProjectionCarriesInputSchema() throws Exception {
        JsonNode schema = MAPPER.readTree("{\"type\":\"object\",\"properties\":{}}");
        WorkflowServiceImpl service = serviceReturning(entity(2L, "c2", schema));

        // 越权查询接口（getAllActiveTools / getAllActiveWorkflows）已随 b8e3134 移除，
        // 这里改为断言批量接口同一投影，避免测试再指向一个不存在的方法。
        List<Map<String, Object>> rows = service.getWorkflowsByIds(List.of(2L));

        assertEquals(1, rows.size());
        assertTrue(rows.get(0).containsKey("inputSchema"),
                "getWorkflowsByIds 漏了 inputSchema，两份投影又开始分叉了");
        assertEquals(schema, rows.get(0).get("inputSchema"));
    }
}
