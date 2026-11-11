package com.minicoze.server.workflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.security.CurrentUserHolder;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.dto.CreateWorkflowRequestDTO;
import com.minicoze.server.workflow.dto.UpdateWorkflowRequestDTO;
import com.minicoze.server.workflow.entity.WorkflowEntity;
import com.minicoze.server.workflow.entity.WorkflowRunEntity;
import com.minicoze.server.workflow.entity.WorkflowRunNodeEntity;
import com.minicoze.server.workflow.mapper.WorkflowMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunNodeMapper;
import com.minicoze.server.workflow.service.WorkflowService;
import com.minicoze.server.workflow.service.engine.VariableResolver;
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
    private final WorkflowRunNodeMapper workflowRunNodeMapper;
    private final ObjectMapper objectMapper;
    private final WorkflowEngine workflowEngine;

    public WorkflowServiceImpl(WorkflowMapper workflowMapper, WorkflowRunMapper workflowRunMapper,
            WorkflowRunNodeMapper workflowRunNodeMapper, ObjectMapper objectMapper, WorkflowEngine workflowEngine) {
        this.workflowMapper = workflowMapper;
        this.workflowRunMapper = workflowRunMapper;
        this.workflowRunNodeMapper = workflowRunNodeMapper;
        this.objectMapper = objectMapper;
        this.workflowEngine = workflowEngine;
    }

    @Override
    public WorkflowDetailVO createWorkflow(CreateWorkflowRequestDTO request) {
        Long count = workflowMapper.selectCount(new LambdaQueryWrapper<WorkflowEntity>().eq(WorkflowEntity::getCode, request.getCode()));
        if (count > 0) throw new BusinessException(ErrorCode.DUPLICATE_SUBMIT, "工作流 code 已存在");

        validateInputSchema(request.getInputSchema());
        validateDefinitionReferences(request.getDefinition());

        WorkflowEntity entity = new WorkflowEntity();
        entity.setCode(request.getCode());
        entity.setName(request.getName());
        entity.setDescription(request.getDescription());
        entity.setDefinition(request.getDefinition());
        entity.setInputSchema(resolveInputSchema(request.getInputSchema(), request.getDefinition()));
        entity.setStatus("draft");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());

        // 🔴 绑定创建人
        entity.setCreatedBy(CurrentUserHolder.requireUserId());

        workflowMapper.insert(entity);
        return toDetailVO(entity);
    }

    @Override
    public List<WorkflowVO> listWorkflows() {
        // 🔴 列表查询必须加上当前用户的过滤
        Long currentUserId = CurrentUserHolder.requireUserId();

        List<WorkflowEntity> list = workflowMapper.selectList(
                new LambdaQueryWrapper<WorkflowEntity>()
                        .isNull(WorkflowEntity::getDeletedAt)
                        // 0 = 系统内置或归属未知。V1.2.6 空迁移导致加列前的历史数据全部是 0，
                        // 不放行的话这批工作流谁都看不到。口径与模型管理、文件模块一致。
                        .and(w -> w.eq(WorkflowEntity::getCreatedBy, currentUserId)
                                .or().eq(WorkflowEntity::getCreatedBy, 0L))
                        .orderByDesc(WorkflowEntity::getUpdatedAt)
        );
        return list.stream().map(this::toVO).collect(Collectors.toList());
    }

    @Override
    public WorkflowDetailVO getWorkflowDetail(String workflowId) {
        return toDetailVO(getEntityOrThrow(workflowId));
    }

    @Override
    public WorkflowDetailVO updateWorkflow(String workflowId, UpdateWorkflowRequestDTO request) {
        validateInputSchema(request.getInputSchema());
        validateDefinitionReferences(request.getDefinition());

        // 🔴 调用了 getEntityOrThrow，里面会自动校验越权
        WorkflowEntity entity = getEntityOrThrow(workflowId);
        if (request.getName() != null) entity.setName(request.getName());
        if (request.getDescription() != null) entity.setDescription(request.getDescription());
        if (request.getDefinition() != null) entity.setDefinition(request.getDefinition());
        if (request.getInputSchema() != null) {
            entity.setInputSchema(request.getInputSchema());
        } else if (request.getDefinition() != null) {
            // 画布变了就重算入参说明：它是 start.inputs 的派生值，不允许出现两份互相漂移的定义
            entity.setInputSchema(deriveInputSchema(request.getDefinition()));
        }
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
            // 🔴 调用了 getEntityOrThrow，里面会自动校验越权
            WorkflowEntity entity = getEntityOrThrow(workflowId);
            if (entity != null) {
                entity.setDeletedAt(LocalDateTime.now());
                entity.setUpdatedAt(LocalDateTime.now());
                workflowMapper.updateById(entity);
            }
        } catch (NumberFormatException ignored) {}
    }

    @Override
    public Map<String,Object> runWorkflow(String workflowId, JsonNode inputParams, String traceId, String toolCallId, String agentId) {
        // 🔴 调用了 getEntityOrThrow，里面会自动校验越权
        WorkflowEntity workflow = getEntityOrThrow(workflowId);
        CanvasGraphDTO graph;
        try {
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
            // 节点明细随运行结果一起返回：前端 RunResultPanel 早就在解析 nodeResults，
            // 一期只返 {runId,success,result}，那段「节点执行详情」从来没渲染过。
            data.put("nodeResults", loadNodeResults(runEntity.getId()));
            return data;
        } catch (BusinessException e) {
            runEntity.setStatus("failed");
            // 🔴 安全截断
            runEntity.setErrorMessage(truncateMsg(e.getMessage()));
            runEntity.setEndedAt(LocalDateTime.now());
            workflowRunMapper.updateById(runEntity);
            throw e;
        } catch (Exception e) {
            runEntity.setStatus("failed");
            // 🔴 安全截断
            runEntity.setErrorMessage(truncateMsg(e.getMessage()));
            runEntity.setEndedAt(LocalDateTime.now());
            workflowRunMapper.updateById(runEntity);
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "工作流执行失败: " + truncateMsg(e.getMessage()));
        }
    }

    // ==================== 【核心E Agent调度内部调用】 ====================
    @Override
    public List<Map<String, Object>> getWorkflowsByIds(List<Long> workflowIds) {
        if (workflowIds == null || workflowIds.isEmpty()) {
            return new ArrayList<>();
        }

        List<WorkflowEntity> workflows = workflowMapper.selectList(
                new LambdaQueryWrapper<WorkflowEntity>()
                        .in(WorkflowEntity::getId, workflowIds)
                        .eq(WorkflowEntity::getStatus, "active")
                        .isNull(WorkflowEntity::getDeletedAt)
        );

        return workflows.stream()
                .map(this::toAgentMetaMap)
                .collect(Collectors.toList());
    }

    // ==================== 私有工具方法 ====================

    /**
     * 🔴 安全截断错误信息，防止超长文本撑爆数据库 VARCHAR 字段
     */
    private String truncateMsg(String msg) {
        if (msg == null) return null;
        return msg.length() > 1000 ? msg.substring(0, 1000) : msg;
    }

    /**
     * 🔴 统一组装给核心 E 的 Map
     */
    private Map<String, Object> toAgentMetaMap(WorkflowEntity w) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", String.valueOf(w.getId()));
        map.put("code", w.getCode());
        map.put("name", w.getName());
        map.put("description", w.getDescription() != null ? w.getDescription() : "");
        map.put("inputSchema", w.getInputSchema());
        return map;
    }

    /**
     * 把本次运行的节点流水组装成前端可直接渲染的数组。
     *
     * <p>字段名与前端 {@code summarizeWorkflowRunResult} 对齐（它认 nodeResults /
     * nodeExecutions / executions 三个候选，取第一个命中）；输入输出保留 JsonNode，
     * 让前端拿到结构化对象而不是转义过的字符串。
     */
    private List<Map<String, Object>> loadNodeResults(Long runId) {
        List<WorkflowRunNodeEntity> nodes = workflowRunNodeMapper.selectList(
                new LambdaQueryWrapper<WorkflowRunNodeEntity>()
                        .eq(WorkflowRunNodeEntity::getRunId, runId)
                        .orderByAsc(WorkflowRunNodeEntity::getId));

        List<Map<String, Object>> results = new ArrayList<>(nodes.size());
        for (WorkflowRunNodeEntity node : nodes) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("nodeId", node.getNodeId());
            item.put("nodeType", node.getNodeType());
            item.put("status", node.getStatus());
            item.put("durationMs", node.getDurationMs());
            item.put("input", node.getInput());
            item.put("output", node.getOutput());
            item.put("errorMessage", node.getErrorMessage());
            item.put("startedAt", node.getStartedAt());
            item.put("endedAt", node.getEndedAt());
            results.add(item);
        }
        return results;
    }

    /**
     * 入参说明（inputSchema）优先取请求里显式传的；没传就由画布派生。
     *
     * <p>为什么要派生：这份 schema 是给核心 E 装配工具用的（它读 inputSchema 生成
     * tool.parameters）。让人手写第二份，必然与 start 节点的 inputs 漂移 ——
     * 一期的实际状态就是 input_schema 列永远是 null，模型只能无参调用（见 docs/42）。
     */
    private JsonNode resolveInputSchema(JsonNode explicitSchema, JsonNode definition) {
        if (explicitSchema != null) {
            return explicitSchema;
        }
        return definition == null ? null : deriveInputSchema(definition);
    }

    /**
     * 从 start 节点的 inputs 生成 JSON Schema。
     *
     * <p>type 映射把 file 归到 string：工作流运行入参目前不接受文件二进制，
     * 给 string 至少不会让模型以为要传一个对象。
     * 没有 start 节点 / 没有 inputs 时返回空 properties，与核心 E 的空 schema 口径一致。
     */
    private JsonNode deriveInputSchema(JsonNode definition) {
        ObjectNode schema = objectMapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        ArrayNode required = objectMapper.createArrayNode();

        JsonNode nodes = definition.get("nodes");
        if (nodes != null && nodes.isArray()) {
            for (JsonNode node : nodes) {
                if (!"start".equals(readText(node, "type"))) {
                    continue;
                }
                JsonNode inputs = node.path("data").path("inputs");
                if (!inputs.isArray()) {
                    continue;
                }
                for (JsonNode field : inputs) {
                    String name = readText(field, "name");
                    if (name == null) {
                        continue;
                    }
                    ObjectNode property = properties.putObject(name);
                    property.put("type", jsonSchemaType(readText(field, "type")));
                    String description = readText(field, "description");
                    if (description != null) {
                        property.put("description", description);
                    }
                    if (field.path("required").asBoolean(false)) {
                        required.add(name);
                    }
                }
            }
        }

        if (!required.isEmpty()) {
            schema.set("required", required);
        }
        return schema;
    }

    /** 画布里的 type 是用户可读类型；JSON Schema 只认标准的那几个 */
    private static String jsonSchemaType(String workflowType) {
        if ("number".equals(workflowType)) {
            return "number";
        }
        if ("boolean".equals(workflowType)) {
            return "boolean";
        }
        // string / file / 未知类型一律按字符串
        return "string";
    }

    private static String readText(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText();
        return (text == null || text.isBlank()) ? null : text.trim();
    }

    /**
     * 保存时校验画布里的变量引用是否都指向真实存在的节点。
     *
     * <p>等到运行时才报「节点尚未执行」已经太晚：用户保存的那一刻就写了一个不存在的 id，
     * 应该当场拒绝并指出是哪个节点引用了谁。只校验「被引用的节点是否存在」，
     * 不校验拓扑顺序 —— 引用后置节点同样跑不通，但那是运行时语义，先不在这里拦。
     */
    private void validateDefinitionReferences(JsonNode definition) {
        if (definition == null || !definition.isObject()) {
            return;
        }
        JsonNode nodes = definition.get("nodes");
        if (nodes == null || !nodes.isArray() || nodes.isEmpty()) {
            return;
        }

        Set<String> nodeIds = new LinkedHashSet<>();
        for (JsonNode node : nodes) {
            if (node.hasNonNull("id")) {
                nodeIds.add(node.get("id").asText());
            }
        }

        for (JsonNode node : nodes) {
            JsonNode data = node.get("data");
            if (data == null || data.isNull()) {
                continue;
            }
            Set<String> unknown = VariableResolver.findUnknownNodes(data.toString(), nodeIds);
            if (!unknown.isEmpty()) {
                String nodeId = node.hasNonNull("id") ? node.get("id").asText() : "(无 id)";
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "节点 [" + nodeId + "] 引用了画布上不存在的节点: " + String.join("、", unknown));
            }
        }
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

    /**
     * 🔴 核心防线：查出实体并校验归属
     */
    private WorkflowEntity getEntityOrThrow(String workflowId) {
        Long id;
        try {
            id = Long.valueOf(workflowId);
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "工作流不存在");
        }
        WorkflowEntity entity = workflowMapper.selectById(id);
        if (entity == null || entity.getDeletedAt() != null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "工作流不存在");
        }

        // 🔴 水平越权拦截。
        // created_by = 0 放行：那是系统内置或 V1.2.6 空迁移期间产生的历史数据，
        // 列表已经放行，这里不放行会出现「列表看得见、点进去说不存在」。
        // 两者口径必须一致，否则用户会以为数据丢了。
        Long currentUserId = CurrentUserHolder.requireUserId();
        Long owner = entity.getCreatedBy();
        if (owner == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "工作流不存在");
        }
        if (!owner.equals(currentUserId) && owner != 0L) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "工作流不存在");
        }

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