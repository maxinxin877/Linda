package com.minicoze.server.workflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.BizException;
import com.minicoze.server.security.TraceIdContext;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.dto.CreateWorkflowRequestDTO;
import com.minicoze.server.workflow.dto.UpdateWorkflowRequestDTO;
import com.minicoze.server.workflow.entity.WorkflowEntity;
import com.minicoze.server.workflow.entity.WorkflowRunEntity;
import com.minicoze.server.workflow.mapper.WorkflowMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunMapper;
import com.minicoze.server.workflow.service.WorkflowService;
import com.minicoze.server.workflow.service.engine.WorkflowEngine; // 你的包路径
import com.minicoze.server.workflow.vo.WorkflowDetailVO;
import com.minicoze.server.workflow.vo.WorkflowVO;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class WorkflowServiceImpl implements WorkflowService {

    private final WorkflowMapper workflowMapper;
    private final WorkflowRunMapper workflowRunMapper;
    private final ObjectMapper objectMapper;
    private final WorkflowEngine workflowEngine;

    public WorkflowServiceImpl(WorkflowMapper workflowMapper,
                               WorkflowRunMapper workflowRunMapper,
                               ObjectMapper objectMapper,
                               WorkflowEngine workflowEngine) {
        this.workflowMapper = workflowMapper;
        this.workflowRunMapper = workflowRunMapper;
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
        try {
            Long id = Long.valueOf(workflowId);
            WorkflowEntity entity = workflowMapper.selectById(id);

            // 如果工作流存在且未删除，才执行软删
            if (entity != null && entity.getDeletedAt() == null) {
                entity.setDeletedAt(LocalDateTime.now());
                entity.setUpdatedAt(LocalDateTime.now());
                workflowMapper.updateById(entity);
            }
            // 如果不存在，直接静默成功
        } catch (NumberFormatException e) {
            System.out.println("删除的 workflowId 格式非法，已忽略: " + workflowId);
        }
    }

    @Override
    public String runWorkflow(String workflowId, JsonNode inputParams, String traceId, String toolCallId) {
        WorkflowEntity workflow = getEntityOrThrow(workflowId);

        String currentTraceId = traceId;
        if (currentTraceId == null || currentTraceId.isEmpty()) {
            // 从上下文中获取，获取不到就重新生成
            currentTraceId = TraceIdContext.get();
            if (currentTraceId == null) {
                currentTraceId = TraceIdContext.newTraceId(); // 组长写的生成 UUID 方法
            }
        }

        // 1. 插入 workflow_run 主流水
        WorkflowRunEntity runEntity = new WorkflowRunEntity();
        runEntity.setWorkflowId(workflow.getId());
        runEntity.setTraceId(currentTraceId);
        // 🌟如果没传 toolCallId，自动生成一个
        if (toolCallId == null || toolCallId.isEmpty()) {
            toolCallId = "call_" + java.util.UUID.randomUUID().toString().substring(0, 8);
        }
        runEntity.setToolCallId(toolCallId);

        runEntity.setToolCallId(toolCallId);
        runEntity.setInput(inputParams != null ? inputParams.toString() : "{}");
        runEntity.setStatus("running");
        runEntity.setStartedAt(LocalDateTime.now());
        workflowRunMapper.insert(runEntity);

        try {
            CanvasGraphDTO graph = objectMapper.readValue(workflow.getDefinition(), CanvasGraphDTO.class);

            String result = workflowEngine.runWorkflow(graph, inputParams, traceId, runEntity.getId());

            runEntity.setStatus("success");
            runEntity.setOutput(result);
            runEntity.setEndedAt(LocalDateTime.now());
            workflowRunMapper.updateById(runEntity);

            return result;

        } catch (Exception e) {
            runEntity.setStatus("failed");
            runEntity.setErrorMessage(e.getMessage());
            runEntity.setEndedAt(LocalDateTime.now());
            workflowRunMapper.updateById(runEntity);

            throw new BizException(50000, "工作流执行失败: " + e.getMessage());
        }
    }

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