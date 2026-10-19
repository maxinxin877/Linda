package com.minicoze.server.workflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.BizException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.dto.CreateWorkflowRequestDTO;
import com.minicoze.server.workflow.dto.UpdateWorkflowRequestDTO;
import com.minicoze.server.workflow.entity.WorkflowEntity;
import com.minicoze.server.workflow.mapper.WorkflowMapper;
import com.minicoze.server.workflow.service.WorkflowService;
import com.minicoze.server.workflow.service.engine.WorkflowEngine;
import com.minicoze.server.workflow.vo.WorkflowDetailVO;
import com.minicoze.server.workflow.vo.WorkflowVO;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class WorkflowServiceImpl implements WorkflowService {

    private final WorkflowMapper workflowMapper;
    private final ObjectMapper objectMapper;
    private final WorkflowEngine workflowEngine;

    public WorkflowServiceImpl(WorkflowMapper workflowMapper, ObjectMapper objectMapper, WorkflowEngine workflowEngine) {
        this.workflowMapper = workflowMapper;
        this.objectMapper = objectMapper;
        this.workflowEngine = workflowEngine;
    }

    @Override
    public WorkflowDetailVO createWorkflow(CreateWorkflowRequestDTO request) {
        Long count = workflowMapper.selectCount(
                new LambdaQueryWrapper<WorkflowEntity>().eq(WorkflowEntity::getCode, request.getCode())
        );
        if (count > 0) {
            throw new BizException(40901, "工作流 code 已存在");
        }

        WorkflowEntity entity = new WorkflowEntity();
        entity.setCode(request.getCode());
        entity.setName(request.getName());
        entity.setDescription(request.getDescription());
        entity.setDefinition(request.getDefinition().toString());
        entity.setStatus("draft");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());

        workflowMapper.insert(entity);
        return toDetailVO(entity);
    }

    @Override
    public List<WorkflowVO> listWorkflows() {
        List<WorkflowEntity> list = workflowMapper.selectList(
                new LambdaQueryWrapper<WorkflowEntity>()
                        .isNull(WorkflowEntity::getDeletedAt)
                        .orderByDesc(WorkflowEntity::getUpdatedAt)
        );
        return list.stream().map(this::toVO).collect(Collectors.toList());
    }

    @Override
    public WorkflowDetailVO getWorkflowDetail(String workflowId) {
        WorkflowEntity entity = getEntityOrThrow(workflowId);
        return toDetailVO(entity);
    }

    @Override
    public WorkflowDetailVO updateWorkflow(String workflowId, UpdateWorkflowRequestDTO request) {
        WorkflowEntity entity = getEntityOrThrow(workflowId);

        if (request.getName() != null) entity.setName(request.getName());
        if (request.getDescription() != null) entity.setDescription(request.getDescription());
        if (request.getDefinition() != null) entity.setDefinition(request.getDefinition().toString());

        entity.setUpdatedAt(LocalDateTime.now());
        workflowMapper.updateById(entity);

        return toDetailVO(entity);
    }

    @Override
    public void deleteWorkflow(String workflowId) {
        WorkflowEntity entity = getEntityOrThrow(workflowId);
        entity.setDeletedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        workflowMapper.updateById(entity);
    }

    @Override
    public String runWorkflow(String workflowId, JsonNode inputParams, String traceId, String toolCallId) {
        // 1. 查工作流
        WorkflowEntity workflow = getEntityOrThrow(workflowId);

        // 2. 把画布 JSON 解析成 CanvasGraphDTO
        CanvasGraphDTO graph;
        try {
            graph = objectMapper.readValue(workflow.getDefinition(), CanvasGraphDTO.class);
        } catch (Exception e) {
            throw new BizException(50000, "画布 JSON 格式错误: " + e.getMessage());
        }

        // 3. 调用执行引擎（把5个参数全都传进去！）
        System.out.println("========== 开始执行工作流 ==========");
        System.out.println("接收到的 traceId: " + traceId + ", toolCallId: " + toolCallId);

        String result = workflowEngine.runWorkflow(
                workflow.getId(),
                graph,
                inputParams,
                traceId,
                toolCallId
        );

        System.out.println("========== 工作流执行完毕 ==========");
        return result;
    }

    // ================= 私有辅助方法 =================

    private WorkflowEntity getEntityOrThrow(String workflowId) {
        Long id;
        try {
            id = Long.valueOf(workflowId);
        } catch (NumberFormatException e) {
            throw new BizException(40400, "工作流不存在");
        }

        WorkflowEntity entity = workflowMapper.selectById(id);
        if (entity == null || entity.getDeletedAt() != null) {
            throw new BizException(40400, "工作流不存在");
        }
        return entity;
    }

    private WorkflowVO toVO(WorkflowEntity entity) {
        return new WorkflowVO(
                String.valueOf(entity.getId()), entity.getName(), entity.getCode(),
                entity.getDescription(), entity.getStatus(), entity.getCreatedAt(), entity.getUpdatedAt()
        );
    }

    private WorkflowDetailVO toDetailVO(WorkflowEntity entity) {
        JsonNode definitionNode = null;
        if (entity.getDefinition() != null) {
            try {
                definitionNode = objectMapper.readTree(entity.getDefinition());
            } catch (Exception ignored) {}
        }
        return new WorkflowDetailVO(
                String.valueOf(entity.getId()), entity.getName(), entity.getCode(),
                entity.getDescription(), definitionNode, entity.getStatus(), entity.getCreatedAt(), entity.getUpdatedAt()
        );
    }
}