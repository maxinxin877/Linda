package com.minicoze.server.workflow.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.config.WorkflowExecutorConfig;
import com.minicoze.server.workflow.entity.WorkflowEntity;
import com.minicoze.server.workflow.entity.WorkflowVersionEntity;
import com.minicoze.server.workflow.mapper.WorkflowMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunNodeMapper;
import com.minicoze.server.workflow.mapper.WorkflowVersionMapper;
import com.minicoze.server.workflow.service.engine.WorkflowEngine;
import com.minicoze.server.workflow.vo.WorkflowVersionVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 工作流发布快照的行为约束。
 *
 * 这几条是发布功能「不能用坏」的底线：版本号必须递增、快照内容必须是发布那一刻的画布、
 * 发布必须把工作流置为 active（否则 Agent 那边看不到），脏画布必须挡在发布之前。
 */
class WorkflowPublishServiceTest {

    private static final long USER_ID = 123L;
    private static final long WORKFLOW_ID = 2100000000000000001L;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private WorkflowMapper workflowMapper;
    private WorkflowVersionMapper workflowVersionMapper;
    private WorkflowServiceImpl service;

    @BeforeEach
    void setUp() {
        workflowMapper = mock(WorkflowMapper.class);
        workflowVersionMapper = mock(WorkflowVersionMapper.class);
        WorkflowRunMapper runMapper = mock(WorkflowRunMapper.class);
        WorkflowRunNodeMapper nodeMapper = mock(WorkflowRunNodeMapper.class);
        WorkflowEngine engine = mock(WorkflowEngine.class);
        ThreadPoolTaskExecutor executor = mock(ThreadPoolTaskExecutor.class);
        service = new WorkflowServiceImpl(workflowMapper, runMapper, nodeMapper, workflowVersionMapper,
                objectMapper, engine, executor);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(String.valueOf(USER_ID), null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 首次发布版本号为1且快照内容等于草稿() {
        WorkflowEntity entity = draftWorkflow(definition("n1", "n2"));
        when(workflowMapper.selectById(WORKFLOW_ID)).thenReturn(entity);
        when(workflowVersionMapper.selectOne(any())).thenReturn(null);

        WorkflowVersionVO vo = service.publishWorkflow(String.valueOf(WORKFLOW_ID), null, "首版");

        assertEquals(1, vo.versionNo());
        assertEquals(2, vo.nodeCount());
        assertEquals("首版", vo.publishNote());

        ArgumentCaptor<WorkflowVersionEntity> captor = ArgumentCaptor.forClass(WorkflowVersionEntity.class);
        verify(workflowVersionMapper).insert(captor.capture());
        WorkflowVersionEntity saved = captor.getValue();
        assertEquals(WORKFLOW_ID, saved.getWorkflowId());
        assertEquals(1, saved.getVersionNo());
        assertEquals(USER_ID, saved.getPublishedBy());
        // 快照就是草稿：发布不允许偷偷改写内容
        assertEquals(entity.getDefinition(), saved.getDefinition());
        // 入参 schema 由 start.inputs 派生，不能留空，否则 Agent 调用时没有入参说明
        assertNotNull(saved.getInputSchema());
        assertEquals("q", saved.getInputSchema().get("required").get(0).asText());
    }

    @Test
    void 再次发布版本号递增且把工作流置为active() {
        WorkflowEntity entity = draftWorkflow(definition("n1"));
        when(workflowMapper.selectById(WORKFLOW_ID)).thenReturn(entity);
        WorkflowVersionEntity latest = new WorkflowVersionEntity();
        latest.setWorkflowId(WORKFLOW_ID);
        latest.setVersionNo(3);
        when(workflowVersionMapper.selectOne(any())).thenReturn(latest);

        WorkflowVersionVO vo = service.publishWorkflow(String.valueOf(WORKFLOW_ID), null, "第三版之后");

        assertEquals(4, vo.versionNo());
        // 发布不同步 status 会出现「发布了但 Agent 工具列表里没有」
        assertEquals("active", entity.getStatus());
        verify(workflowMapper).updateById(entity);
    }

    @Test
    void 请求体带画布时以请求体为准且不改草稿() {
        WorkflowEntity entity = draftWorkflow(definition("n1"));
        when(workflowMapper.selectById(WORKFLOW_ID)).thenReturn(entity);
        when(workflowVersionMapper.selectOne(any())).thenReturn(null);

        JsonNode override = definition("n1", "n2", "n3");
        service.publishWorkflow(String.valueOf(WORKFLOW_ID), override, null);

        ArgumentCaptor<WorkflowVersionEntity> captor = ArgumentCaptor.forClass(WorkflowVersionEntity.class);
        verify(workflowVersionMapper).insert(captor.capture());
        assertEquals(3, captor.getValue().getDefinition().get("nodes").size());
        // 草稿保持原样：发布动作不替用户保存他没确认的改动
        assertEquals(1, entity.getDefinition().get("nodes").size());
    }

    @Test
    void 空画布拒绝发布() {
        WorkflowEntity entity = draftWorkflow(null);
        when(workflowMapper.selectById(WORKFLOW_ID)).thenReturn(entity);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.publishWorkflow(String.valueOf(WORKFLOW_ID), null, null));
        assertTrue(ex.getMessage().contains("画布为空"));
        verify(workflowVersionMapper, never()).insert(any(WorkflowVersionEntity.class));
    }

    @Test
    void 引用不存在节点的画布拒绝发布() {
        WorkflowEntity entity = draftWorkflow(dirtyDefinition());
        when(workflowMapper.selectById(WORKFLOW_ID)).thenReturn(entity);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.publishWorkflow(String.valueOf(WORKFLOW_ID), null, null));
        assertTrue(ex.getMessage().contains("n2"), "错误信息要点出被引用的节点 id");
        verify(workflowVersionMapper, never()).insert(any(WorkflowVersionEntity.class));
        verify(workflowMapper, never()).updateById(any(WorkflowEntity.class));
    }

    @Test
    void 查不存在的版本返回40400而不是空结果() {
        WorkflowEntity entity = draftWorkflow(definition("n1"));
        when(workflowMapper.selectById(WORKFLOW_ID)).thenReturn(entity);
        when(workflowVersionMapper.selectOne(any())).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.getWorkflowVersion(String.valueOf(WORKFLOW_ID), 9));
        assertTrue(ex.getMessage().contains("没有第 9 版"));
    }

    @Test
    void 版本列表按版本号倒序由数据库排序() {
        WorkflowEntity entity = draftWorkflow(definition("n1"));
        when(workflowMapper.selectById(WORKFLOW_ID)).thenReturn(entity);
        WorkflowVersionEntity v2 = new WorkflowVersionEntity();
        v2.setId(2L);
        v2.setWorkflowId(WORKFLOW_ID);
        v2.setVersionNo(2);
        v2.setDefinition(definition("n1", "n2"));
        v2.setPublishedAt(LocalDateTime.now());
        WorkflowVersionEntity v1 = new WorkflowVersionEntity();
        v1.setId(1L);
        v1.setWorkflowId(WORKFLOW_ID);
        v1.setVersionNo(1);
        v1.setDefinition(definition("n1"));
        v1.setPublishedAt(LocalDateTime.now().minusHours(1));
        when(workflowVersionMapper.selectList(any())).thenReturn(List.of(v2, v1));

        List<WorkflowVersionVO> versions = service.listWorkflowVersions(String.valueOf(WORKFLOW_ID));

        assertEquals(List.of(2, 1), versions.stream().map(WorkflowVersionVO::versionNo).toList());
        assertEquals(2, versions.get(0).nodeCount());
    }

    @Test
    void 未发布时查询版本列表返回空列表() {
        WorkflowEntity entity = draftWorkflow(definition("n1"));
        when(workflowMapper.selectById(WORKFLOW_ID)).thenReturn(entity);
        when(workflowVersionMapper.selectList(any())).thenReturn(List.of());

        assertTrue(service.listWorkflowVersions(String.valueOf(WORKFLOW_ID)).isEmpty());
        verify(workflowVersionMapper, times(1)).selectList(any());
    }

    @Test
    void 发布参数合法时不会重复插入同号版本() {
        // 并发点两次发布：唯一索引抛 DuplicateKeyException，业务层必须翻译成 40901
        WorkflowEntity entity = draftWorkflow(definition("n1"));
        when(workflowMapper.selectById(WORKFLOW_ID)).thenReturn(entity);
        when(workflowVersionMapper.selectOne(any())).thenReturn(null);
        when(workflowVersionMapper.insert(any(WorkflowVersionEntity.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("uk_workflow_version_no"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.publishWorkflow(String.valueOf(WORKFLOW_ID), null, null));
        assertEquals(40901, ex.getCode());
    }

    // ==================== 造数据 ====================

    private WorkflowEntity draftWorkflow(JsonNode definition) {
        WorkflowEntity entity = new WorkflowEntity();
        entity.setId(WORKFLOW_ID);
        entity.setCode("publish_test");
        entity.setName("发布测试");
        entity.setDefinition(definition);
        entity.setStatus("draft");
        entity.setCreatedBy(USER_ID);
        return entity;
    }

    private JsonNode definition(String... nodeIds) {
        var root = objectMapper.createObjectNode();
        var nodes = root.putArray("nodes");
        var edges = root.putArray("edges");
        for (String nodeId : nodeIds) {
            var node = nodes.addObject();
            node.put("id", nodeId);
            if ("n1".equals(nodeId)) {
                node.put("type", "start");
                var data = node.putObject("data");
                var inputs = data.putArray("inputs");
                var input = inputs.addObject();
                input.put("name", "q");
                input.put("type", "string");
                input.put("required", true);
            } else {
                node.put("type", "end");
                node.putObject("data");
            }
        }
        for (int i = 1; i < nodeIds.length; i++) {
            var edge = edges.addObject();
            edge.put("id", "e" + i);
            edge.put("source", nodeIds[i - 1]);
            edge.put("target", nodeIds[i]);
        }
        return root;
    }

    private JsonNode dirtyDefinition() {
        var root = objectMapper.createObjectNode();
        var nodes = root.putArray("nodes");
        var start = nodes.addObject();
        start.put("id", "n1");
        start.put("type", "start");
        start.putObject("data");
        var end = nodes.addObject();
        end.put("id", "n3");
        end.put("type", "end");
        // 引用了一个画布上不存在的 n2
        end.putObject("data").put("answer", "{{n2.output}}");
        root.putArray("edges");
        return root;
    }
}
