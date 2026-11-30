package com.minicoze.server.workflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.support.JsonTruncator;
import com.minicoze.server.security.CurrentUserHolder;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.dto.CreateWorkflowRequestDTO;
import com.minicoze.server.workflow.dto.UpdateWorkflowRequestDTO;
import com.minicoze.server.workflow.entity.WorkflowEntity;
import com.minicoze.server.workflow.entity.WorkflowRunEntity;
import com.minicoze.server.workflow.entity.WorkflowRunNodeEntity;
import com.minicoze.server.workflow.entity.WorkflowVersionEntity;
import com.minicoze.server.workflow.mapper.WorkflowMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunMapper;
import com.minicoze.server.workflow.mapper.WorkflowRunNodeMapper;
import com.minicoze.server.workflow.mapper.WorkflowVersionMapper;
import com.minicoze.server.workflow.service.WorkflowService;
import com.minicoze.server.workflow.service.engine.VariableResolver;
import com.minicoze.server.workflow.service.engine.WorkflowEngine;
import com.minicoze.server.workflow.support.UrlGuard;
import com.minicoze.server.workflow.vo.WorkflowDetailVO;
import com.minicoze.server.workflow.vo.WorkflowVO;
import com.minicoze.server.workflow.vo.WorkflowVersionVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import com.minicoze.server.config.WorkflowExecutorConfig;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class WorkflowServiceImpl implements WorkflowService {

    private static final Logger log = LoggerFactory.getLogger(WorkflowServiceImpl.class);

    private final WorkflowMapper workflowMapper;
    private final WorkflowRunMapper workflowRunMapper;
    private final WorkflowRunNodeMapper workflowRunNodeMapper;
    private final WorkflowVersionMapper workflowVersionMapper;
    private final ObjectMapper objectMapper;
    private final WorkflowEngine workflowEngine;
    private final ThreadPoolTaskExecutor workflowExecutor;

    public WorkflowServiceImpl(WorkflowMapper workflowMapper, WorkflowRunMapper workflowRunMapper,
            WorkflowRunNodeMapper workflowRunNodeMapper, WorkflowVersionMapper workflowVersionMapper,
            ObjectMapper objectMapper, WorkflowEngine workflowEngine,
            @Qualifier(WorkflowExecutorConfig.WORKFLOW_EXECUTOR) ThreadPoolTaskExecutor workflowExecutor) {
        this.workflowMapper = workflowMapper;
        this.workflowRunMapper = workflowRunMapper;
        this.workflowRunNodeMapper = workflowRunNodeMapper;
        this.workflowVersionMapper = workflowVersionMapper;
        this.objectMapper = objectMapper;
        this.workflowEngine = workflowEngine;
        this.workflowExecutor = workflowExecutor;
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
        // 🔴 不要再包 try/catch 吞 NumberFormatException。
        // getEntityOrThrow 已经把「非法 id / 不存在 / 非本人」统一翻译成 40400，
        // 外层再吞一次会让这三种失败全部返回成功：前端提示删除成功、
        // 列表刷新后记录还在，用户只会怀疑数据错乱。
        // 与 getWorkflow / updateWorkflow 保持同一口径：查不到就是 40400。
        WorkflowEntity entity = getEntityOrThrow(workflowId);
        entity.setDeletedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        workflowMapper.updateById(entity);
    }

    @Override
    public Map<String,Object> runWorkflow(String workflowId, JsonNode inputParams, String traceId, String toolCallId, String agentId) {
        return runWorkflow(workflowId, null, inputParams, traceId, toolCallId, agentId);
    }

    @Override
    public Map<String,Object> runWorkflow(String workflowId, Integer versionNo, JsonNode inputParams,
                                          String traceId, String toolCallId, String agentId) {
        WorkflowEntity workflow = getEntityOrThrow(workflowId);
        ResolvedGraph resolved = resolveGraphForRun(workflow, agentId, versionNo);
        CanvasGraphDTO graph = resolved.graph();
        WorkflowRunEntity runEntity = createRun(workflow, inputParams, traceId, toolCallId);

        try {
            JsonNode result = workflowEngine.runWorkflow(graph, inputParams, traceId, runEntity.getId(), agentId);
            finishRun(runEntity, "success", result, null);
            Map<String, Object> data = buildRunData(runEntity, result, graph);
            data.put("success", true);
            putDefinitionVersion(data, resolved);
            return data;
        } catch (BusinessException e) {
            // 失败也要把统计带回去：前端要展示失败节点、耗时与已产生的 token，
            // 只给一句 message 等于让人抓瞎。业务码仍走 errorCode，HTTP 语义不变。
            finishRun(runEntity, "failed", null, e.getMessage());
            Map<String, Object> data = buildRunData(runEntity, null, graph);
            data.put("success", false);
            data.put("errorCode", e.getCode());
            data.put("errorMessage", truncateMsg(e.getMessage()));
            putDefinitionVersion(data, resolved);
            return data;
        } catch (Exception e) {
            finishRun(runEntity, "failed", null, e.getMessage());
            Map<String, Object> data = buildRunData(runEntity, null, graph);
            data.put("success", false);
            data.put("errorCode", ErrorCode.INTERNAL_ERROR.getCode());
            data.put("errorMessage", "工作流执行失败: " + truncateMsg(e.getMessage()));
            putDefinitionVersion(data, resolved);
            return data;
        }
    }

    /**
     * 异步运行：请求线程只做「鉴权 + 解析画布 + 建运行记录」，执行丢给工作流专用线程池。
     *
     * <p>为什么鉴权必须在请求线程做完：{@code CurrentUserHolder} 是 ThreadLocal，
     * 线程池里拿不到当前用户，异步线程再去做归属校验必然失败（或更糟：拿不到就放行）。
     * 所以先取实体、验归属，再把纯执行交给后台。
     *
     * <p>返回的 {@code runId} 用于前端轮询 {@code GET /api/workflow-runs/{runId}}。
     */
    @Override
    public Map<String,Object> startWorkflowRunAsync(String workflowId, JsonNode inputParams, String traceId, String toolCallId, String agentId) {
        WorkflowEntity workflow = getEntityOrThrow(workflowId);
        ResolvedGraph resolved = resolveGraphForRun(workflow, agentId);
        CanvasGraphDTO graph = resolved.graph();
        WorkflowRunEntity runEntity = createRun(workflow, inputParams, traceId, toolCallId);
        final Long runId = runEntity.getId();

        try {
            workflowExecutor.execute(() -> {
                try {
                    JsonNode result = workflowEngine.runWorkflow(graph, inputParams, traceId, runId, agentId);
                    finishRun(runEntity, "success", result, null);
                } catch (Exception e) {
                    // 后台线程没有人接异常，必须自己收尾，否则运行记录永远停在 running
                    log.error("异步工作流执行失败 runId={}", runId, e);
                    finishRun(runEntity, "failed", null, e.getMessage());
                }
            });
        } catch (Exception e) {
            finishRun(runEntity, "failed", null, "任务提交失败: " + e.getMessage());
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "工作流任务提交失败");
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("runId", runId);
        data.put("status", "running");
        data.put("async", true);
        putDefinitionVersion(data, resolved);
        return data;
    }

    /** 按 runId 查运行快照，供前端轮询节点状态（不做实时推送，1 秒一次足够） */
    @Override
    public Map<String,Object> getRunDetail(String runId) {
        Long id;
        try {
            id = Long.valueOf(runId);
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "运行记录不存在");
        }
        WorkflowRunEntity runEntity = workflowRunMapper.selectById(id);
        if (runEntity == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "运行记录不存在");
        }
        // 归属校验：走工作流详情那条口径（不存在/越权都是 404，不暴露存在性）
        WorkflowEntity workflow = getEntityOrThrow(String.valueOf(runEntity.getWorkflowId()));
        CanvasGraphDTO graph = parseGraph(workflow);
        Map<String, Object> data = buildRunData(runEntity, runEntity.getOutput(), graph);
        data.put("success", "success".equals(runEntity.getStatus()));
        return data;
    }

    // ==================== 运行记录的公共组装 ====================

    private CanvasGraphDTO parseGraph(WorkflowEntity workflow) {
        return parseGraph(workflow.getDefinition());
    }

    /**
     * 解析任意一份画布 JSON。
     *
     * 单独抽出来的原因：跑草稿时走 workflow.definition，跑线上时走
     * workflow_version.definition，两条来源必须是同一套解析逻辑，
     * 否则「草稿能跑、发布版跑不了」这种问题会极难复现。
     */
    private CanvasGraphDTO parseGraph(JsonNode definition) {
        if (definition == null || definition.isNull()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "画布为空");
        }
        try {
            return objectMapper.treeToValue(definition, CanvasGraphDTO.class);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "画布 JSON 格式错误");
        }
    }

    private WorkflowRunEntity createRun(WorkflowEntity workflow, JsonNode inputParams, String traceId, String toolCallId) {
        WorkflowRunEntity runEntity = new WorkflowRunEntity();
        runEntity.setWorkflowId(workflow.getId());
        runEntity.setTraceId(traceId);
        runEntity.setToolCallId(toolCallId != null ? toolCallId : "call_" + System.currentTimeMillis());
        runEntity.setInput(inputParams);
        runEntity.setStatus("running");
        runEntity.setStartedAt(LocalDateTime.now());
        workflowRunMapper.insert(runEntity);
        return runEntity;
    }

    private void finishRun(WorkflowRunEntity runEntity, String status, JsonNode result, String errorMessage) {
        runEntity.setStatus(status);
        if (result != null) {
            // 落库的最终输出同样压到 100KB：响应体用的是本方法入参 result（未截断），
            // 只有库里的历史记录受限，演示时看到的仍是完整回答
            runEntity.setOutput(JsonTruncator.truncate(result));
        }
        if (errorMessage != null) {
            runEntity.setErrorMessage(truncateMsg(errorMessage));
        }
        runEntity.setEndedAt(LocalDateTime.now());

        // token 汇总要落库：它是「这次运行花了多少」的长期记录，不能只在响应里算一次；
        // 失败也写 —— 已经消耗掉的额度不会因为失败而退回。
        Map<String, Object> usage = aggregateUsage(loadRunNodes(runEntity.getId()));
        runEntity.setPromptTokens((Integer) usage.get("promptTokens"));
        runEntity.setCompletionTokens((Integer) usage.get("completionTokens"));
        runEntity.setTotalTokens((Integer) usage.get("totalTokens"));
        runEntity.setModelCalls((Integer) usage.get("modelCalls"));

        try {
            workflowRunMapper.updateById(runEntity);
        } catch (Exception e) {
            // 收尾失败不能盖掉原始错误：日志留痕，调用方继续按原状态返回
            log.error("运行记录收尾失败 runId={}", runEntity.getId(), e);
        }
    }

    /**
     * 组装一次运行的对外快照：状态、总耗时、token 汇总、节点明细。
     *
     * <p>{@code from}（节点入边来源）取自<b>当前</b>画布定义 —— 运行记录里没有存画布快照。
     * 一期不做版本，工作流被改动后回看旧运行，连线关系可能与当时不同；这是已知取舍，
     * 等 v2.1 做「运行快照」时再补。
     */
    private Map<String, Object> buildRunData(WorkflowRunEntity runEntity, JsonNode result, CanvasGraphDTO graph) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("runId", runEntity.getId());
        data.put("status", runEntity.getStatus());
        // 失败原因必须出现在详情里：中止、超时、额度熔断都只有这一句人类可读的解释，
        // 前端以前只能看到「failed」而不知道是被谁停掉的
        data.put("errorMessage", runEntity.getErrorMessage());
        data.put("durationMs", elapsedMs(runEntity));
        if (result != null) {
            data.put("result", result);
        }

        List<WorkflowRunNodeEntity> nodes = loadRunNodes(runEntity.getId());
        Map<String, Object> usage = aggregateUsage(nodes);
        data.put("usage", usage);
        data.put("nodeResults", toNodeResults(nodes, graph));
        data.put("failedNodeId", failedNodeId(nodes));
        return data;
    }

    private List<WorkflowRunNodeEntity> loadRunNodes(Long runId) {
        return workflowRunNodeMapper.selectList(
                new LambdaQueryWrapper<WorkflowRunNodeEntity>()
                        .eq(WorkflowRunNodeEntity::getRunId, runId)
                        .orderByAsc(WorkflowRunNodeEntity::getId));
    }

    /** 总耗时：库里只存起止时间，现算；未结束（异步执行中）返回 null，前端据此显示"进行中" */
    private Integer elapsedMs(WorkflowRunEntity runEntity) {
        if (runEntity.getStartedAt() == null || runEntity.getEndedAt() == null) {
            return null;
        }
        long ms = java.time.Duration.between(runEntity.getStartedAt(), runEntity.getEndedAt()).toMillis();
        return ms < 0 ? null : (int) ms;
    }

    /**
     * 汇总 token：LLM 节点把 usage 写进自己的 output（promptTokens/completionTokens/...），
     * 这里按节点流水累加。没有模型调用时 modelCalls=0、token 全 0，前端按 0 展示即可。
     */
    private Map<String, Object> aggregateUsage(List<WorkflowRunNodeEntity> nodes) {
        int prompt = 0;
        int completion = 0;
        int total = 0;
        int calls = 0;
        for (WorkflowRunNodeEntity node : nodes) {
            JsonNode output = node.getOutput();
            // 节点输出在库里可能是「被序列化两次的字符串」：执行器返回的就是 String，
            // JacksonTypeHandler 再把它当字符串写进 json 列。不解开这一层，永远是 TextNode，
            // 统计恒为 0 —— 实测踩过（total_tokens 一直是 null）。
            if (output != null && output.isTextual()) {
                try {
                    output = objectMapper.readTree(output.asText());
                } catch (Exception ignored) {
                    continue;
                }
            }
            if (output == null || !output.isObject()) {
                continue;
            }
            if (output.hasNonNull("promptTokens")) {
                prompt += output.get("promptTokens").asInt();
                completion += output.path("completionTokens").asInt();
                total += output.path("totalTokens").asInt();
                calls += Math.max(1, output.path("modelCalls").asInt());
            }
        }
        Map<String, Object> usage = new LinkedHashMap<>();
        usage.put("promptTokens", prompt);
        usage.put("completionTokens", completion);
        usage.put("totalTokens", total);
        usage.put("modelCalls", calls);
        return usage;
    }

    private List<Map<String, Object>> toNodeResults(List<WorkflowRunNodeEntity> nodes, CanvasGraphDTO graph) {
        List<Map<String, Object>> results = new ArrayList<>(nodes.size());
        int seq = 0;
        for (WorkflowRunNodeEntity node : nodes) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("seq", ++seq);
            item.put("nodeId", node.getNodeId());
            item.put("nodeType", node.getNodeType());
            item.put("iteration", node.getIteration());
            item.put("status", node.getStatus());
            item.put("durationMs", node.getDurationMs());
            item.put("input", node.getInput());
            item.put("output", node.getOutput());
            item.put("errorMessage", node.getErrorMessage());
            item.put("startedAt", node.getStartedAt());
            item.put("endedAt", node.getEndedAt());
            item.put("from", inboundSources(graph, node.getNodeId()));
            results.add(item);
        }
        return results;
    }

    /** 某个节点的入边来源节点 id（前端用来判断"哪条连线该亮"） */
    private List<String> inboundSources(CanvasGraphDTO graph, String nodeId) {
        List<String> sources = new ArrayList<>();
        if (graph == null || graph.getEdges() == null || nodeId == null) {
            return sources;
        }
        for (CanvasGraphDTO.Edge edge : graph.getEdges()) {
            if (nodeId.equals(edge.getTarget()) && !sources.contains(edge.getSource())) {
                sources.add(edge.getSource());
            }
        }
        return sources;
    }

    private String failedNodeId(List<WorkflowRunNodeEntity> nodes) {
        for (WorkflowRunNodeEntity node : nodes) {
            if ("failed".equals(node.getStatus())) {
                return node.getNodeId();
            }
        }
        return null;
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

        Map<Long, JsonNode> publishedSchemas = latestPublishedSchemas(
                workflows.stream().map(WorkflowEntity::getId).collect(Collectors.toList()));

        return workflows.stream()
                .map(w -> toAgentMetaMap(w, publishedSchemas.get(w.getId())))
                .collect(Collectors.toList());
    }

    // ==================== 发布与版本 ====================

    @Override
    public WorkflowVersionVO publishWorkflow(String workflowId, JsonNode definitionOverride, String note) {
        WorkflowEntity workflow = getEntityOrThrow(workflowId);

        JsonNode definition = definitionOverride != null && !definitionOverride.isNull()
                ? definitionOverride
                : workflow.getDefinition();
        if (definition == null || definition.isNull()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "画布为空，无法发布");
        }
        // 发布是「对外承诺」的最后一道关：引用不存在的节点这种脏画布不能上线
        validateDefinitionReferences(definition);
        JsonNode inputSchema = resolveInputSchema(null, definition);

        int nextVersionNo = latestVersionNo(workflow.getId()) + 1;
        WorkflowVersionEntity version = new WorkflowVersionEntity();
        version.setWorkflowId(workflow.getId());
        version.setVersionNo(nextVersionNo);
        version.setDefinition(definition);
        version.setInputSchema(inputSchema);
        version.setPublishNote(note);
        version.setPublishedBy(CurrentUserHolder.requireUserId());
        version.setPublishedAt(LocalDateTime.now());
        try {
            workflowVersionMapper.insert(version);
        } catch (DuplicateKeyException e) {
            // 两个人同时点发布：唯一索引挡住同号，第二个请求必须看到明确提示，
            // 不能两个都返回成功（否则版本列表里会出现两条同号记录）
            throw new BusinessException(ErrorCode.DUPLICATE_SUBMIT, "该工作流刚被发布过，请刷新后重试");
        }

        // 发布即上线：Agent 侧只认 status=active，不同步会出现「发布了但 Agent 看不到」
        workflow.setStatus("active");
        workflow.setUpdatedAt(LocalDateTime.now());
        workflowMapper.updateById(workflow);

        log.info("工作流发布成功 workflowId={} versionNo={} publishedBy={}",
                workflow.getId(), nextVersionNo, version.getPublishedBy());
        return toVersionVO(version, definition);
    }

    @Override
    public List<WorkflowVersionVO> listWorkflowVersions(String workflowId) {
        WorkflowEntity workflow = getEntityOrThrow(workflowId);
        List<WorkflowVersionEntity> versions = workflowVersionMapper.selectList(
                new LambdaQueryWrapper<WorkflowVersionEntity>()
                        .eq(WorkflowVersionEntity::getWorkflowId, workflow.getId())
                        .orderByDesc(WorkflowVersionEntity::getVersionNo));
        return versions.stream()
                .map(v -> toVersionVO(v, v.getDefinition()))
                .collect(Collectors.toList());
    }

    @Override
    public Map<String, Object> getWorkflowVersion(String workflowId, Integer versionNo) {
        WorkflowEntity workflow = getEntityOrThrow(workflowId);
        if (versionNo == null || versionNo < 1) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "版本号必须是正整数");
        }
        WorkflowVersionEntity version = workflowVersionMapper.selectOne(
                new LambdaQueryWrapper<WorkflowVersionEntity>()
                        .eq(WorkflowVersionEntity::getWorkflowId, workflow.getId())
                        .eq(WorkflowVersionEntity::getVersionNo, versionNo));
        if (version == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "该工作流没有第 " + versionNo + " 版");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("versionNo", version.getVersionNo());
        data.put("publishNote", version.getPublishNote());
        data.put("publishedBy", version.getPublishedBy() == null ? null : String.valueOf(version.getPublishedBy()));
        data.put("publishedAt", version.getPublishedAt());
        data.put("inputSchema", version.getInputSchema());
        data.put("definition", version.getDefinition());
        return data;
    }

    // ==================== 私有工具方法 ====================

    /**
     * 🔴 安全截断错误信息，防止超长文本撑爆数据库 VARCHAR 字段
     */
    private String truncateMsg(String msg) {
        if (msg == null) return null;
        return msg.length() > 1000 ? msg.substring(0, 1000) : msg;
    }

    /** 本次执行实际用的画布来源。versionNo 为 null 表示按草稿执行。 */
    private record ResolvedGraph(CanvasGraphDTO graph, Integer versionNo) {}

    /**
     * 决定这次跑哪份画布。
     *
     * <p>规则：带 agentId 的调用来自 Agent，属于用户画布之外的线上链路，一律跑最后一次发布；
     * 不带 agentId 的是编辑器里的「运行」按钮，must 跑草稿 —— 否则改一半的画布没法调试，
     * 而且「运行」看到的结果会和画布上画的不是一回事，排查起来只会更乱。
     *
     * <p>没有发布过时降级为草稿并打 warn：宁可让演示/联调能跑，也不要 Agent 直接报错，
     * 但日志必须留痕，因为这种执行的版本不可复现。
     */
    private ResolvedGraph resolveGraphForRun(WorkflowEntity workflow, String agentId, Integer requestedVersionNo) {
        if (requestedVersionNo != null) {
            WorkflowVersionEntity version = workflowVersionMapper.selectOne(
                    new LambdaQueryWrapper<WorkflowVersionEntity>()
                            .eq(WorkflowVersionEntity::getWorkflowId, workflow.getId())
                            .eq(WorkflowVersionEntity::getVersionNo, requestedVersionNo));
            if (version == null) throw new BusinessException(ErrorCode.NOT_FOUND, "指定工作流版本不存在");
            return new ResolvedGraph(parseGraph(version.getDefinition()), version.getVersionNo());
        }
        if (agentId == null || agentId.isBlank()) {
            return new ResolvedGraph(parseGraph(workflow.getDefinition()), null);
        }
        WorkflowVersionEntity published = latestVersion(workflow.getId());
        if (published == null) {
            log.warn("工作流 {} 尚未发布，Agent 调用降级为草稿执行，版本不可复现", workflow.getId());
            return new ResolvedGraph(parseGraph(workflow.getDefinition()), null);
        }
        return new ResolvedGraph(parseGraph(published.getDefinition()), published.getVersionNo());
    }

    private ResolvedGraph resolveGraphForRun(WorkflowEntity workflow, String agentId) {
        return resolveGraphForRun(workflow, agentId, null);
    }

    private void putDefinitionVersion(Map<String, Object> data, ResolvedGraph resolved) {
        data.put("definitionVersion", resolved.versionNo());
    }

    private WorkflowVersionEntity latestVersion(Long workflowId) {
        return workflowVersionMapper.selectOne(new LambdaQueryWrapper<WorkflowVersionEntity>()
                .eq(WorkflowVersionEntity::getWorkflowId, workflowId)
                .orderByDesc(WorkflowVersionEntity::getVersionNo)
                .last("LIMIT 1"));
    }

    private int latestVersionNo(Long workflowId) {
        WorkflowVersionEntity latest = latestVersion(workflowId);
        return latest == null || latest.getVersionNo() == null ? 0 : latest.getVersionNo();
    }

    private WorkflowVersionVO toVersionVO(WorkflowVersionEntity version, JsonNode definition) {
        int nodeCount = 0;
        if (definition != null) {
            JsonNode nodes = definition.get("nodes");
            if (nodes != null && nodes.isArray()) {
                nodeCount = nodes.size();
            }
        }
        return new WorkflowVersionVO(
                version.getId(),
                version.getVersionNo(),
                version.getPublishNote(),
                version.getPublishedBy(),
                version.getPublishedAt(),
                nodeCount);
    }

    /**
     * 🔴 统一组装给核心 E 的 Map
     *
     * <p>入参说明优先取「已发布版本」的 schema：草稿里改了 start 的入参但还没发布，
     * 提前透出会让模型按错的 schema 传参，等到运行时才报「缺少必填入参」，很难查。
     */
    private Map<String, Object> toAgentMetaMap(WorkflowEntity w, JsonNode publishedSchema) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", String.valueOf(w.getId()));
        map.put("code", w.getCode());
        map.put("name", w.getName());
        map.put("description", w.getDescription() != null ? w.getDescription() : "");
        map.put("inputSchema", publishedSchema != null ? publishedSchema : w.getInputSchema());
        map.put("versionNo", latestVersionNo(w.getId()));
        return map;
    }

    /**
     * 批量取各工作流最新发布版本的入参 schema。
     *
     * <p>一次查询按 workflow_id IN (...) 取回全部版本再在内存里取每个工作流的最大版本号，
     * 而不是每个工作流单独查一次：Agent 工具列表动辄十几个工作流，
     * 循环查库是典型的 N+1。
     */
    private Map<Long, JsonNode> latestPublishedSchemas(List<Long> workflowIds) {
        if (workflowIds == null || workflowIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<WorkflowVersionEntity> versions = workflowVersionMapper.selectList(
                new LambdaQueryWrapper<WorkflowVersionEntity>()
                        .in(WorkflowVersionEntity::getWorkflowId, workflowIds)
                        .orderByDesc(WorkflowVersionEntity::getVersionNo));
        Map<Long, JsonNode> schemas = new HashMap<>();
        for (WorkflowVersionEntity version : versions) {
            // 结果已按 versionNo 倒序，首次出现的即最新版
            schemas.putIfAbsent(version.getWorkflowId(), version.getInputSchema());
        }
        return schemas;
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
            item.put("iteration", node.getIteration());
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
        Map<String, String> nodeTypes = new LinkedHashMap<>();
        for (JsonNode node : nodes) {
            if (node.hasNonNull("id")) {
                String id = node.get("id").asText();
                nodeIds.add(id);
                nodeTypes.put(id, node.path("type").asText(""));
            }
        }

        // 主流程连线上的节点：循环体节点必须不在其中，否则它会被主流程和循环各跑一次
        Set<String> wiredNodeIds = new LinkedHashSet<>();
        JsonNode edges = definition.get("edges");
        if (edges != null && edges.isArray()) {
            for (JsonNode edge : edges) {
                if (edge.hasNonNull("source")) {
                    wiredNodeIds.add(edge.get("source").asText());
                }
                if (edge.hasNonNull("target")) {
                    wiredNodeIds.add(edge.get("target").asText());
                }
            }
        }

        // 循环体内引用的 {{item.xxx}} / {{loop_1.xxx}} 不是画布上的节点 id，
        // 而是循环每轮注入的临时上下文。不把它们算作合法前缀的话，
        // 任何带循环的画布都会在保存时被判「引用了不存在的节点」
        Set<String> loopScopedNames = new LinkedHashSet<>();
        for (JsonNode node : nodes) {
            if (!"loop".equals(node.path("type").asText())) {
                continue;
            }
            JsonNode data = node.get("data");
            if (data == null || data.isNull()) {
                continue;
            }
            if (node.hasNonNull("id")) {
                loopScopedNames.add(node.get("id").asText());
            }
            String itemVar = data.hasNonNull("itemVar") ? data.get("itemVar").asText("") : "";
            loopScopedNames.add(itemVar.isBlank() ? "item" : itemVar);
        }

        for (JsonNode node : nodes) {
            JsonNode data = node.get("data");
            if (data == null || data.isNull()) {
                continue;
            }
            String nodeId = node.hasNonNull("id") ? node.get("id").asText() : "(无 id)";
            Set<String> unknown = VariableResolver.findUnknownNodes(data.toString(), nodeIds);
            unknown.removeAll(loopScopedNames);
            if (!unknown.isEmpty()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "节点 [" + nodeId + "] 引用了画布上不存在的节点: " + String.join("、", unknown));
            }
            // HTTP 节点的地址在保存时先过一遍形态校验：等运行时才报"必须 https"，
            // 使用者已经点过一次运行、看到的是运行失败而不是配置错误
            if ("http".equals(node.path("type").asText())) {
                String url = data.hasNonNull("url") ? data.get("url").asText() : null;
                if (url == null || url.isBlank()) {
                    throw new BusinessException(ErrorCode.PARAM_INVALID,
                            "节点 [" + nodeId + "] 是 HTTP 节点，必须填写请求地址（url）");
                }
                UrlGuard.validateForSave(url, "节点 [" + nodeId + "] 的 url");
            }
            if ("loop".equals(node.path("type").asText())) {
                validateLoopNode(data, nodeId, nodeIds, nodeTypes, wiredNodeIds);
            }
        }
    }

    /**
     * 循环节点的保存时校验。
     *
     * <p>为什么这些必须在保存时拦：循环的错误一旦拖到运行时，表现是「跑了一半才炸」
     * 或者更糟的「循环体被跑了两次，钱多花一倍」——后者不会报错，只会数字不对。
     *
     * <p>不校验 maxIterations 上限：越界由引擎夹到 100，属于策略而非配置错误，
     * 保存时拒绝反而让人没法先画图后调参数。
     */
    private void validateLoopNode(JsonNode data, String nodeId, Set<String> nodeIds,
                                  Map<String, String> nodeTypes, Set<String> wiredNodeIds) {
        String bodyNodeId = data.hasNonNull("bodyNode") ? data.get("bodyNode").asText() : null;
        if (bodyNodeId == null || bodyNodeId.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "节点 [" + nodeId + "] 是循环节点，必须指定循环体节点（bodyNode）");
        }
        if (!nodeIds.contains(bodyNodeId)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "节点 [" + nodeId + "] 的循环体节点不存在: " + bodyNodeId);
        }
        String bodyType = nodeTypes.getOrDefault(bodyNodeId, "");
        if ("start".equals(bodyType) || "end".equals(bodyType)
                || "condition".equals(bodyType) || "loop".equals(bodyType)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "节点 [" + nodeId + "] 的循环体不能是 " + bodyType + " 节点");
        }
        if (wiredNodeIds.contains(bodyNodeId)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "节点 [" + bodyNodeId + "] 被设为循环体，不能再接主流程连线（否则会被执行两次）");
        }

        if ("count".equalsIgnoreCase(data.path("mode").asText("array"))) {
            if (data.path("count").asInt(0) <= 0) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "节点 [" + nodeId + "] 的循环次数必须大于 0");
            }
            return;
        }
        // items 有两种合法形态：真实数组，或「装着 JSON 数组的字符串」（编辑器里手填时是后者）。
        // 只看 asText 会把真实数组判成空串，从而拒掉合法画布
        JsonNode itemsNode = data.get("items");
        boolean hasItems = itemsNode != null && !itemsNode.isNull()
                && (itemsNode.isArray() ? !itemsNode.isEmpty() : !itemsNode.asText("").isBlank());
        if (!hasItems) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "节点 [" + nodeId + "] 是数组循环，必须指定要遍历的数组（items）");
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
