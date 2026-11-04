package com.minicoze.server.workflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.dto.CreateWorkflowRequestDTO;
import com.minicoze.server.workflow.dto.UpdateWorkflowRequestDTO;
import com.minicoze.server.workflow.entity.WorkflowEntity;
import com.minicoze.server.workflow.entity.WorkflowRunEntity;
import com.minicoze.server.workflow.mapper.WorkflowMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunMapper;
import com.minicoze.server.workflow.service.WorkflowService;
import com.minicoze.server.workflow.service.engine.WorkflowEngine;
import com.minicoze.server.workflow.vo.WorkflowDetailVO;
import com.minicoze.server.workflow.vo.WorkflowVO;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class WorkflowServiceImpl implements WorkflowService {

    private final WorkflowMapper workflowMapper;
    private final WorkflowRunMapper workflowRunMapper;
    private final ObjectMapper objectMapper;
    private final WorkflowEngine workflowEngine;

    public WorkflowServiceImpl(WorkflowMapper workflowMapper, WorkflowRunMapper workflowRunMapper, ObjectMapper objectMapper, WorkflowEngine workflowEngine) {
        this.workflowMapper = workflowMapper;
        this.workflowRunMapper = workflowRunMapper;
        this.objectMapper = objectMapper;
        this.workflowEngine = workflowEngine;
    }

    @Override
    public WorkflowDetailVO createWorkflow(CreateWorkflowRequestDTO request) {
        Long count = workflowMapper.selectCount(new LambdaQueryWrapper<WorkflowEntity>().eq(WorkflowEntity::getCode, request.getCode()));
        if (count > 0) throw new BusinessException(ErrorCode.DUPLICATE_SUBMIT, "工作流 code 已存在");

        // 🔴 升级版校验
        validateInputSchema(request.getInputSchema());

        WorkflowEntity entity = new WorkflowEntity();
        entity.setCode(request.getCode());
        entity.setName(request.getName());
        entity.setDescription(request.getDescription());
        entity.setDefinition(request.getDefinition()); // 🌟 直接传 JsonNode
        entity.setInputSchema(request.getInputSchema());
        entity.setStatus("draft");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        workflowMapper.insert(entity);
        return toDetailVO(entity);
    }

    @Override
    public List<WorkflowVO> listWorkflows() {
        List<WorkflowEntity> list = workflowMapper.selectList(new LambdaQueryWrapper<WorkflowEntity>().isNull(WorkflowEntity::getDeletedAt).orderByDesc(WorkflowEntity::getUpdatedAt));
        return list.stream().map(this::toVO).collect(Collectors.toList());
    }

    @Override
    public WorkflowDetailVO getWorkflowDetail(String workflowId) {
        return toDetailVO(getEntityOrThrow(workflowId));
    }

    @Override
    public WorkflowDetailVO updateWorkflow(String workflowId, UpdateWorkflowRequestDTO request) {
        // 🔴 升级版校验
        validateInputSchema(request.getInputSchema());

        WorkflowEntity entity = getEntityOrThrow(workflowId);
        if (request.getName() != null) entity.setName(request.getName());
        if (request.getDescription() != null) entity.setDescription(request.getDescription());
        if (request.getDefinition() != null) entity.setDefinition(request.getDefinition()); // 🌟 直接传 JsonNode
        if (request.getInputSchema() != null) entity.setInputSchema(request.getInputSchema());
        if (request.getStatus() != null) {
            entity.setStatus(request.getStatus());
        }

        entity.setUpdatedAt(LocalDateTime.now());
        workflowMapper.updateById(entity);
        return toDetailVO(entity);
    }

    @Override
    public void deleteWorkflow(String workflowId) {
        try {
            Long id = Long.valueOf(workflowId);
            WorkflowEntity entity = workflowMapper.selectById(id);
            if (entity != null && entity.getDeletedAt() == null) {
                entity.setDeletedAt(LocalDateTime.now());
                entity.setUpdatedAt(LocalDateTime.now());
                workflowMapper.updateById(entity);
            }
        } catch (NumberFormatException ignored) {}
    }

    @Override
    public Map<String,Object> runWorkflow(String workflowId, JsonNode inputParams, String traceId, String toolCallId, String agentId) {
        WorkflowEntity workflow = getEntityOrThrow(workflowId);
        CanvasGraphDTO graph;
        try {
            // 用 treeToValue 解析 JsonNode
            graph = objectMapper.treeToValue(workflow.getDefinition(), CanvasGraphDTO.class);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "画布 JSON 格式错误");
        }

        WorkflowRunEntity runEntity = new WorkflowRunEntity();
        runEntity.setWorkflowId(workflow.getId());
        runEntity.setTraceId(traceId);
        runEntity.setToolCallId(toolCallId != null ? toolCallId : "call_" + System.currentTimeMillis());
        runEntity.setInput(inputParams);
        runEntity.setStatus("running");
        runEntity.setStartedAt(LocalDateTime.now());
        workflowRunMapper.insert(runEntity);

        try {
            JsonNode result = workflowEngine.runWorkflow(graph, inputParams, traceId, runEntity.getId(), agentId);

            runEntity.setStatus("success");
            if (result != null) {
                runEntity.setOutput(result);
            }
            runEntity.setEndedAt(LocalDateTime.now());
            workflowRunMapper.updateById(runEntity);

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("runId", runEntity.getId());
            data.put("success", true);
            data.put("result", result != null ? result : objectMapper.createObjectNode());
            return data;
        } catch (BusinessException e) {
            // ✅ 业务异常（如环检测失败、缺少配置）：流水记为 failed，并且把 40000 原样抛出
            runEntity.setStatus("failed");
            runEntity.setErrorMessage(e.getMessage());
            runEntity.setEndedAt(LocalDateTime.now());
            workflowRunMapper.updateById(runEntity);
            throw e;  // 前端会收到 code: 40000
        } catch (Exception e) {
            // ✅ 系统异常（如空指针、断网）：流水记为 failed，包成 50000 抛出
            runEntity.setStatus("failed");
            runEntity.setErrorMessage(e.getMessage());
            runEntity.setEndedAt(LocalDateTime.now());
            workflowRunMapper.updateById(runEntity);
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "工作流执行失败: " + e.getMessage());
        }
    }

    // ==================== 【核心E Agent调度内部调用】 ====================
    @Override
    public List<Map<String, Object>> getWorkflowsByIds(List<Long> workflowIds) {
        if (workflowIds == null || workflowIds.isEmpty()) {
            return new ArrayList<>();
        }

        // 🌟 在 SQL 层面直接过滤掉：非 active 的、已软删除的
        List<WorkflowEntity> workflows = workflowMapper.selectList(
                new LambdaQueryWrapper<WorkflowEntity>()
                        .in(WorkflowEntity::getId, workflowIds)
                        .eq(WorkflowEntity::getStatus, "active")
                        .isNull(WorkflowEntity::getDeletedAt)
        );

        // 组装并返回
        return workflows.stream()
                .map(this::toAgentMetaMap)
                .collect(Collectors.toList());
    }

    @Override
    public List<Map<String, Object>> getAllActiveWorkflows() {
        // 查全量，不需要传 ID
        List<WorkflowEntity> workflows = workflowMapper.selectList(
                new LambdaQueryWrapper<WorkflowEntity>()
                        .eq(WorkflowEntity::getStatus, "active")
                        .isNull(WorkflowEntity::getDeletedAt)
        );

        return workflows.stream()
                .map(this::toAgentMetaMap)
                .collect(Collectors.toList());
    }

    // ==================== 私有工具方法 ====================

    /**
     * 🔴 统一组装给核心 E 的 Map，避免两处代码分叉漏字段
     */
    private Map<String, Object> toAgentMetaMap(WorkflowEntity w) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", String.valueOf(w.getId())); // 保持字符串防精度丢失
        map.put("code", w.getCode());
        map.put("name", w.getName());
        map.put("description", w.getDescription() != null ? w.getDescription() : "");
        map.put("inputSchema", w.getInputSchema()); // 🔴 核心字段
        return map;
    }

    /**
     * 🔴 校验 inputSchema 必须是 object 类型的 JSON Schema
     */
    private void validateInputSchema(JsonNode schema) {
        if (schema == null) return;

        if (!schema.isObject()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "inputSchema 必须是 JSON 对象");
        }

        JsonNode type = schema.get("type");
        if (type != null && !"object".equals(type.asText())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "inputSchema.type 只能是 object");
        }
    }

    private WorkflowEntity getEntityOrThrow(String workflowId) {
        Long id;
        try {
            id = Long.valueOf(workflowId);
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "工作流不存在");
        }
        WorkflowEntity entity = workflowMapper.selectById(id);
        if (entity == null || entity.getDeletedAt() != null) throw new BusinessException(ErrorCode.NOT_FOUND, "工作流不存在");
        return entity;
    }

    private WorkflowVO toVO(WorkflowEntity entity) {
        return new WorkflowVO(entity.getId(), entity.getName(), entity.getCode(), entity.getDescription(), entity.getStatus(), entity.getCreatedAt(), entity.getUpdatedAt());
    }

    private WorkflowDetailVO toDetailVO(WorkflowEntity entity) {
        return new WorkflowDetailVO(
                entity.getId(),
                entity.getName(),
                entity.getCode(),
                entity.getDescription(),
                entity.getDefinition(),
                entity.getInputSchema(),
                entity.getStatus(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}