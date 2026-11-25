package com.minicoze.server.workflow.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.entity.WorkflowEntity;
import com.minicoze.server.workflow.entity.WorkflowVersionEntity;
import com.minicoze.server.workflow.mapper.WorkflowMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunNodeMapper;
import com.minicoze.server.workflow.mapper.WorkflowVersionMapper;
import com.minicoze.server.workflow.service.engine.WorkflowEngine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 循环节点的保存时校验。
 *
 * 这些错误放着不拦会有很贵的后果：循环体被主流程也跑一次 = 同样的钱花两遍；
 * 循环体写成条件节点 = 跑到第二轮才发现输入不对。所以必须在发布（保存）这一步拒绝，
 * 并且错误信息要能直接指出是哪个节点。
 */
class WorkflowLoopSaveValidationTest {

    private static final long USER_ID = 123L;
    private static final long WORKFLOW_ID = 2100000000000000009L;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private WorkflowMapper workflowMapper;
    private WorkflowVersionMapper workflowVersionMapper;
    private WorkflowServiceImpl service;

    @BeforeEach
    void setUp() {
        workflowMapper = mock(WorkflowMapper.class);
        workflowVersionMapper = mock(WorkflowVersionMapper.class);
        service = new WorkflowServiceImpl(workflowMapper, mock(WorkflowRunMapper.class),
                mock(WorkflowRunNodeMapper.class), workflowVersionMapper, objectMapper,
                mock(WorkflowEngine.class), mock(ThreadPoolTaskExecutor.class));

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(String.valueOf(USER_ID), null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 没指定循环体时拒绝发布() {
        ObjectNode loopData = loopData();
        loopData.remove("bodyNode");

        BusinessException ex = reject(definition(loopData, true, "plugin"));

        assertTrue(ex.getMessage().contains("必须指定循环体节点"), "实际: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("n2"), "错误信息要点出循环节点 id");
    }

    @Test
    void 循环体节点不存在时拒绝发布() {
        ObjectNode loopData = loopData();
        loopData.put("bodyNode", "n_gone");

        BusinessException ex = reject(definition(loopData, false, "plugin"));

        assertTrue(ex.getMessage().contains("循环体节点不存在"), "实际: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("n_gone"));
    }

    @Test
    void 循环体是条件节点时拒绝发布() {
        ObjectNode loopData = loopData();
        loopData.put("bodyNode", "n_body");

        BusinessException ex = reject(definition(loopData, true, "condition"));

        assertTrue(ex.getMessage().contains("不能是 condition 节点"), "实际: " + ex.getMessage());
    }

    @Test
    void 循环体同时接在主流程上时拒绝发布() {
        ObjectNode loopData = loopData();

        // 循环体被主流程连上：它会在主流程里跑一次、再被循环跑 N 次，花钱翻倍且结果不对
        BusinessException ex = reject(definition(loopData, true, "plugin"));

        assertTrue(ex.getMessage().contains("不能再接主流程连线"), "实际: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("n_body"));
    }

    @Test
    void 次数模式必须给正数() {
        ObjectNode loopData = loopData();
        loopData.put("mode", "count");
        loopData.remove("items");
        loopData.put("count", 0);

        BusinessException ex = reject(definition(loopData, false, "plugin"));

        assertTrue(ex.getMessage().contains("循环次数必须大于 0"), "实际: " + ex.getMessage());
    }

    @Test
    void 数组模式必须给items() {
        ObjectNode loopData = loopData();
        loopData.remove("items");

        BusinessException ex = reject(definition(loopData, false, "plugin"));

        assertTrue(ex.getMessage().contains("必须指定要遍历的数组"), "实际: " + ex.getMessage());
    }

    @Test
    void 循环体内引用item与loop自身不算引用不存在的节点() {
        // {{item.value}} / {{n2.value}} 是循环每轮注入的上下文，不是画布节点 id。
        // 老的校验只认画布节点，会把所有带循环的画布判成「引用了不存在的节点」
        ObjectNode loopData = loopData();
        loopData.putArray("items").add(1).add(2);

        ObjectNode definition = (ObjectNode) definition(loopData, false, "assign");
        ObjectNode bodyData = (ObjectNode) definition.get("nodes").get(3).get("data");
        bodyData.putArray("assignments").addObject()
                .put("name", "echo")
                .put("value", "{{item.value}}/{{n2.value}}");

        WorkflowEntity entity = draft(definition);
        when(workflowMapper.selectById(WORKFLOW_ID)).thenReturn(entity);
        when(workflowVersionMapper.selectOne(any())).thenReturn(null);

        assertEquals(1, service.publishWorkflow(String.valueOf(WORKFLOW_ID), null, null).versionNo());
    }

    @Test
    void items是真实数组时能发布() {
        // 对照用例：合法画布不能被误拒。编辑器里 items 可能是 JSON 字符串也可能是数组，
        // 只认字符串会把「拖进来就配好」的画布挡在门外
        ObjectNode loopData = loopData();
        loopData.putArray("items").add(1).add(2);

        WorkflowEntity entity = draft(definition(loopData, false, "plugin"));
        when(workflowMapper.selectById(WORKFLOW_ID)).thenReturn(entity);
        when(workflowVersionMapper.selectOne(any())).thenReturn(null);

        assertEquals(1, service.publishWorkflow(String.valueOf(WORKFLOW_ID), null, null).versionNo());
        verify(workflowVersionMapper).insert(any(WorkflowVersionEntity.class));
    }

    // ==================== 造数据 ====================

    private BusinessException reject(JsonNode definition) {
        WorkflowEntity entity = draft(definition);
        when(workflowMapper.selectById(WORKFLOW_ID)).thenReturn(entity);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.publishWorkflow(String.valueOf(WORKFLOW_ID), null, null));
        verify(workflowVersionMapper, never()).insert(any(WorkflowVersionEntity.class));
        return ex;
    }

    private WorkflowEntity draft(JsonNode definition) {
        WorkflowEntity entity = new WorkflowEntity();
        entity.setId(WORKFLOW_ID);
        entity.setCode("loop_validation_test");
        entity.setName("循环校验");
        entity.setDefinition(definition);
        entity.setStatus("draft");
        entity.setCreatedBy(USER_ID);
        return entity;
    }

    private ObjectNode loopData() {
        ObjectNode data = objectMapper.createObjectNode();
        data.put("mode", "array");
        data.put("items", "[1,2]");
        data.put("bodyNode", "n_body");
        data.put("itemVar", "item");
        return data;
    }

    /**
     * start(n1) → loop(n2) → end(n3)，循环体 n_body 是独立节点。
     *
     * @param wireBody true 时把 n_body 也串进主流程，用来验证「循环体不能接主流程」这条
     */
    private JsonNode definition(ObjectNode loopData, boolean wireBody, String bodyType) {
        ObjectNode root = objectMapper.createObjectNode();
        ArrayNode nodes = root.putArray("nodes");
        ArrayNode edges = root.putArray("edges");

        ObjectNode start = nodes.addObject();
        start.put("id", "n1");
        start.put("type", "start");
        start.putObject("data");

        ObjectNode loop = nodes.addObject();
        loop.put("id", "n2");
        loop.put("type", "loop");
        loop.set("data", loopData);

        ObjectNode end = nodes.addObject();
        end.put("id", "n3");
        end.put("type", "end");
        end.putObject("data");

        ObjectNode body = nodes.addObject();
        body.put("id", "n_body");
        body.put("type", bodyType);
        body.putObject("data");

        edge(edges, "e1", "n1", "n2");
        edge(edges, "e2", "n2", "n3");
        if (wireBody) {
            edge(edges, "e3", "n1", "n_body");
        }
        return root;
    }

    private void edge(ArrayNode edges, String id, String source, String target) {
        ObjectNode edge = edges.addObject();
        edge.put("id", id);
        edge.put("source", source);
        edge.put("target", target);
    }
}
