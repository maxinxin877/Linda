package com.minicoze.server.workflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.config.WorkflowExecutorConfig;
import com.minicoze.server.plugin.service.PluginService;
import com.minicoze.server.plugin.vo.ToolInvokeVO;
import com.minicoze.server.security.CurrentUserHolder;
import com.minicoze.server.security.TraceIdContext;
import com.minicoze.server.workflow.dto.CreateEvalCaseRequestDTO;
import com.minicoze.server.workflow.dto.CreateEvalDatasetRequestDTO;
import com.minicoze.server.workflow.dto.CreatePluginEvalDatasetRequestDTO;
import com.minicoze.server.workflow.dto.ImportEvalCasesRequestDTO;
import com.minicoze.server.workflow.entity.EvalCaseEntity;
import com.minicoze.server.workflow.entity.EvalCaseResultEntity;
import com.minicoze.server.workflow.entity.EvalDatasetEntity;
import com.minicoze.server.workflow.entity.EvalRunEntity;
import com.minicoze.server.workflow.mapper.EvalCaseMapper;
import com.minicoze.server.workflow.mapper.EvalCaseResultMapper;
import com.minicoze.server.workflow.mapper.EvalDatasetMapper;
import com.minicoze.server.workflow.mapper.EvalRunMapper;
import com.minicoze.server.workflow.service.EvalService;
import com.minicoze.server.workflow.service.WorkflowService;
import com.minicoze.server.workflow.service.eval.EvalScorer;
import com.minicoze.server.workflow.vo.EvalCaseResultVO;
import com.minicoze.server.workflow.vo.EvalCaseVO;
import com.minicoze.server.workflow.vo.EvalCompareVO;
import com.minicoze.server.workflow.vo.EvalDatasetVO;
import com.minicoze.server.workflow.vo.EvalRunVO;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 评测服务的实现。
 *
 * 两处容易踩的坑写在前面：
 * - 批量执行跑在工作流线程池里，而线程池线程没有 SecurityContext。工作流运行要做归属校验
 * （getEntityOrThrow 读当前用户），所以必须显式把「数据集创建者」身份放到该线程上，
 * 否则每条用例都会 40100，看起来像权限 bug。
 * - 用例逐条串行跑，而不是并发。评测的意义是「可比较」，并发会让耗时指标和限流行为
 * 都不可复现；真要提速，应该先解决工作流侧的并发语义。
 */
@Service
public class EvalServiceImpl implements EvalService {

    private static final Logger log = LoggerFactory.getLogger(EvalServiceImpl.class);
    private static final String STATUS_RUNNING = "running";
    private static final String STATUS_SUCCESS = "success";
    private static final String STATUS_FAILED = "failed";
    private static final String STATUS_SKIPPED = "skipped";
    private static final int MAX_CASES_PER_IMPORT = 200;
    private static final String TARGET_WORKFLOW = "workflow";
    private static final String TARGET_PLUGIN = "plugin";

    private final EvalDatasetMapper datasetMapper;
    private final EvalCaseMapper caseMapper;
    private final EvalRunMapper runMapper;
    private final EvalCaseResultMapper resultMapper;
    private final WorkflowService workflowService;
    private final PluginService pluginService;
    private final EvalScorer scorer;
    private final ObjectMapper objectMapper;
    private final ThreadPoolTaskExecutor executor;

    public EvalServiceImpl(EvalDatasetMapper datasetMapper,
                           EvalCaseMapper caseMapper,
                           EvalRunMapper runMapper,
                           EvalCaseResultMapper resultMapper,
                           WorkflowService workflowService,
                           PluginService pluginService,
                           EvalScorer scorer,
                           ObjectMapper objectMapper,
                           @Qualifier(WorkflowExecutorConfig.WORKFLOW_EXECUTOR) ThreadPoolTaskExecutor executor) {
        this.datasetMapper = datasetMapper;
        this.caseMapper = caseMapper;
        this.runMapper = runMapper;
        this.resultMapper = resultMapper;
        this.workflowService = workflowService;
        this.pluginService = pluginService;
        this.scorer = scorer;
        this.objectMapper = objectMapper;
        this.executor = executor;
    }

    // ==================== 数据集 ====================

    @Override
    public EvalDatasetVO createDataset(CreateEvalDatasetRequestDTO request) {
        Long userId = CurrentUserHolder.requireUserId();
        if (request == null || request.name() == null || request.name().isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "数据集名称不能为空");
        }
        Long workflowId = parseId(request.workflowId(), "workflowId");
        // 借工作流详情的归属校验：不存在或不是自己的，都会在这里被挡掉
        workflowService.getWorkflowDetail(request.workflowId());

        EvalDatasetEntity entity = new EvalDatasetEntity();
        entity.setWorkflowId(workflowId);
        // target_id 是唯一的目标指针：V2.2.5 之后工作流评测也走它，
        // workflow_id 只留给历史数据与「按工作流查」的老接口
        entity.setTargetType(TARGET_WORKFLOW);
        entity.setTargetId(workflowId);
        entity.setName(request.name().trim());
        entity.setDescription(request.description());
        entity.setCreatedBy(userId);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(entity.getCreatedAt());
        datasetMapper.insert(entity);
        return EvalDatasetVO.of(entity, 0);
    }

    @Override
    public EvalDatasetVO createPluginDataset(CreatePluginEvalDatasetRequestDTO request) {
        Long userId = CurrentUserHolder.requireUserId();
        if (request == null || request.name() == null || request.name().isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "数据集名称不能为空");
        }
        if (request.toolCode() == null || request.toolCode().isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "toolCode 不能为空");
        }
        Long pluginId = parseId(request.pluginId(), "pluginId");
        // 借插件详情的归属校验：不是自己的插件会在这里被挡掉，
        // 否则等于给「给别人的插件跑一批用例」开了口子，还会往对方流水里写记录
        pluginService.getPluginDetail(String.valueOf(pluginId));

        EvalDatasetEntity entity = new EvalDatasetEntity();
        entity.setTargetType(TARGET_PLUGIN);
        entity.setTargetId(pluginId);
        entity.setToolCode(request.toolCode().trim());
        entity.setName(request.name().trim());
        entity.setDescription(request.description());
        entity.setCreatedBy(userId);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(entity.getCreatedAt());
        datasetMapper.insert(entity);
        return EvalDatasetVO.of(entity, 0);
    }

    @Override
    public List<EvalDatasetVO> listDatasets(String workflowId) {
        Long userId = CurrentUserHolder.requireUserId();
        LambdaQueryWrapper<EvalDatasetEntity> wrapper = new LambdaQueryWrapper<EvalDatasetEntity>()
                .isNull(EvalDatasetEntity::getDeletedAt)
                .eq(EvalDatasetEntity::getCreatedBy, userId)
                .orderByDesc(EvalDatasetEntity::getCreatedAt);
        if (workflowId != null && !workflowId.isBlank()) {
            // 显式指定工作流时只看工作流评测，否则插件数据集会混进工作流的用例页
            wrapper.eq(EvalDatasetEntity::getTargetType, TARGET_WORKFLOW)
                    .eq(EvalDatasetEntity::getTargetId, parseId(workflowId, "workflowId"));
        }
        List<EvalDatasetEntity> datasets = datasetMapper.selectList(wrapper);
        List<EvalDatasetVO> result = new ArrayList<>(datasets.size());
        for (EvalDatasetEntity dataset : datasets) {
            result.add(EvalDatasetVO.of(dataset, countCases(dataset.getId())));
        }
        return result;
    }

    @Override
    public List<EvalDatasetVO> listPluginDatasets(String pluginId) {
        Long userId = CurrentUserHolder.requireUserId();
        LambdaQueryWrapper<EvalDatasetEntity> wrapper = new LambdaQueryWrapper<EvalDatasetEntity>()
                .isNull(EvalDatasetEntity::getDeletedAt)
                .eq(EvalDatasetEntity::getCreatedBy, userId)
                .eq(EvalDatasetEntity::getTargetType, TARGET_PLUGIN)
                .orderByDesc(EvalDatasetEntity::getCreatedAt);
        if (pluginId != null && !pluginId.isBlank()) {
            wrapper.eq(EvalDatasetEntity::getTargetId, parseId(pluginId, "pluginId"));
        }
        List<EvalDatasetEntity> datasets = datasetMapper.selectList(wrapper);
        List<EvalDatasetVO> result = new ArrayList<>(datasets.size());
        for (EvalDatasetEntity dataset : datasets) {
            result.add(EvalDatasetVO.of(dataset, countCases(dataset.getId())));
        }
        return result;
    }

    @Override
    public void deleteDataset(String datasetId) {
        EvalDatasetEntity dataset = requireDataset(datasetId);
        // 软删除：历史 eval_run 还挂着它，物理删会留下一堆孤儿记录
        dataset.setDeletedAt(LocalDateTime.now());
        dataset.setUpdatedAt(LocalDateTime.now());
        datasetMapper.updateById(dataset);
    }

    // ==================== 用例 ====================

    @Override
    public EvalCaseVO createCase(String datasetId, CreateEvalCaseRequestDTO request) {
        EvalDatasetEntity dataset = requireDataset(datasetId);
        validateCase(request);
        EvalCaseEntity entity = buildCase(dataset.getId(), request);
        caseMapper.insert(entity);
        return toCaseVO(entity);
    }

    @Override
    public List<EvalCaseVO> listCases(String datasetId) {
        EvalDatasetEntity dataset = requireDataset(datasetId);
        List<EvalCaseEntity> cases = caseMapper.selectList(new LambdaQueryWrapper<EvalCaseEntity>()
                .eq(EvalCaseEntity::getDatasetId, dataset.getId())
                .orderByAsc(EvalCaseEntity::getCreatedAt));
        List<EvalCaseVO> result = new ArrayList<>(cases.size());
        for (EvalCaseEntity item : cases) {
            result.add(toCaseVO(item));
        }
        return result;
    }

    @Override
    @Transactional
    public int importCases(String datasetId, ImportEvalCasesRequestDTO request) {
        EvalDatasetEntity dataset = requireDataset(datasetId);
        if (request == null || request.cases() == null || request.cases().isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "没有可导入的用例");
        }
        if (request.cases().size() > MAX_CASES_PER_IMPORT) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "单次最多导入 " + MAX_CASES_PER_IMPORT + " 条用例，当前 " + request.cases().size() + " 条");
        }
        // 先全量校验再落库：导入到一半失败会留下半套用例，之后没人说得清少了哪几条
        for (int i = 0; i < request.cases().size(); i++) {
            try {
                validateCase(request.cases().get(i));
            } catch (BusinessException ex) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "第 " + (i + 1) + " 条用例不合法：" + ex.getMessage());
            }
        }
        int inserted = 0;
        for (CreateEvalCaseRequestDTO item : request.cases()) {
            caseMapper.insert(buildCase(dataset.getId(), item));
            inserted++;
        }
        return inserted;
    }

    @Override
    public void deleteCase(String datasetId, String caseId) {
        EvalDatasetEntity dataset = requireDataset(datasetId);
        EvalCaseEntity entity = caseMapper.selectById(parseId(caseId, "caseId"));
        if (entity == null || !dataset.getId().equals(entity.getDatasetId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "用例不存在: " + caseId);
        }
        caseMapper.deleteById(entity.getId());
    }

    // ==================== 批量执行 ====================

    @Override
    public EvalRunVO startRun(String datasetId, Integer maxFailures) {
        Long userId = CurrentUserHolder.requireUserId();
        EvalDatasetEntity dataset = requireDataset(datasetId);
        List<EvalCaseEntity> cases = caseMapper.selectList(new LambdaQueryWrapper<EvalCaseEntity>()
                .eq(EvalCaseEntity::getDatasetId, dataset.getId())
                .eq(EvalCaseEntity::getEnabled, true)
                .orderByAsc(EvalCaseEntity::getCreatedAt));
        if (cases.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "该数据集没有启用的用例，先加用例再跑");
        }

        EvalRunEntity run = new EvalRunEntity();
        run.setDatasetId(dataset.getId());
        run.setWorkflowId(dataset.getWorkflowId());
        run.setTargetType(TARGET_WORKFLOW);
        run.setStatus(STATUS_RUNNING);
        run.setTotal(cases.size());
        run.setPassed(0);
        run.setFailed(0);
        run.setSkipped(0);
        run.setTotalTokens(0L);
        run.setStartedAt(LocalDateTime.now());
        run.setCreatedBy(userId);
        runMapper.insert(run);

        // 复制成不可变列表：执行期间用户可能继续加用例，批次口径必须固定
        List<EvalCaseEntity> snapshot = List.copyOf(cases);
        Long runId = run.getId();
        Long workflowId = dataset.getWorkflowId();
        int limit = maxFailures == null ? 0 : maxFailures;
        executor.execute(() -> executeBatch(runId, snapshot, limit, userId,
                evalCase -> runOneCase(runId, workflowId, evalCase)));
        return toRunVO(run);
    }

    @Override
    public EvalRunVO startPluginRun(String datasetId, Integer maxFailures) {
        Long userId = CurrentUserHolder.requireUserId();
        EvalDatasetEntity dataset = requireDataset(datasetId);
        if (!TARGET_PLUGIN.equals(dataset.getTargetType())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "该数据集不是插件评测，请用 /eval/datasets/{id}/runs 跑工作流评测");
        }
        List<EvalCaseEntity> cases = caseMapper.selectList(new LambdaQueryWrapper<EvalCaseEntity>()
                .eq(EvalCaseEntity::getDatasetId, dataset.getId())
                .eq(EvalCaseEntity::getEnabled, true)
                .orderByAsc(EvalCaseEntity::getCreatedAt));
        if (cases.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "该数据集没有启用的用例，先加用例再跑");
        }

        EvalRunEntity run = new EvalRunEntity();
        run.setDatasetId(dataset.getId());
        run.setTargetType(TARGET_PLUGIN);
        run.setPluginId(dataset.getTargetId());
        run.setToolCode(dataset.getToolCode());
        run.setStatus(STATUS_RUNNING);
        run.setTotal(cases.size());
        run.setPassed(0);
        run.setFailed(0);
        run.setSkipped(0);
        run.setTotalTokens(0L);
        run.setStartedAt(LocalDateTime.now());
        run.setCreatedBy(userId);
        runMapper.insert(run);

        List<EvalCaseEntity> snapshot = List.copyOf(cases);
        Long runId = run.getId();
        Long pluginId = dataset.getTargetId();
        String toolCode = dataset.getToolCode();
        int limit = maxFailures == null ? 0 : maxFailures;
        executor.execute(() -> executeBatch(runId, snapshot, limit, userId,
                evalCase -> runPluginCase(runId, pluginId, toolCode, evalCase)));
        return toRunVO(run);
    }

    @Override
    public EvalRunVO getRun(String evalRunId) {
        EvalRunEntity run = runMapper.selectById(parseId(evalRunId, "evalRunId"));
        if (run == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "评测批次不存在: " + evalRunId);
        }
        requireDataset(String.valueOf(run.getDatasetId()));
        return toRunVO(run);
    }

    @Override
    public List<EvalCaseResultVO> listResults(String evalRunId) {
        EvalRunEntity run = runMapper.selectById(parseId(evalRunId, "evalRunId"));
        if (run == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "评测批次不存在: " + evalRunId);
        }
        requireDataset(String.valueOf(run.getDatasetId()));
        List<EvalCaseResultEntity> rows = resultMapper.selectList(new LambdaQueryWrapper<EvalCaseResultEntity>()
                .eq(EvalCaseResultEntity::getEvalRunId, run.getId())
                .orderByAsc(EvalCaseResultEntity::getId));
        List<EvalCaseResultVO> result = new ArrayList<>(rows.size());
        for (EvalCaseResultEntity row : rows) {
            result.add(new EvalCaseResultVO(
                    String.valueOf(row.getCaseId()),
                    row.getCaseName(),
                    row.getWorkflowRunId() == null ? null : String.valueOf(row.getWorkflowRunId()),
                    row.getStatus(),
                    Boolean.TRUE.equals(row.getPassed()),
                    row.getDurationMs(),
                    row.getTotalTokens(),
                    row.getScores(),
                    row.getErrorMessage()));
        }
        return result;
    }

    @Override
    public EvalCompareVO compareRuns(String baseRunId, String targetRunId) {
        EvalRunEntity base = loadRun(baseRunId);
        EvalRunEntity target = loadRun(targetRunId);
        // 同一个数据集才可比：换数据集等于换了整套用例，差异会全是「只在一边存在」
        if (!java.util.Objects.equals(base.getDatasetId(), target.getDatasetId())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "两次批次不属于同一个评测集，无法对比（base datasetId=" + base.getDatasetId()
                            + "，target datasetId=" + target.getDatasetId() + "）");
        }
        if (java.util.Objects.equals(base.getId(), target.getId())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "同一个批次不能和自己对比");
        }
        requireDataset(String.valueOf(base.getDatasetId()));

        Map<Long, EvalCaseResultEntity> baseRows = indexByCaseId(base.getId());
        Map<Long, EvalCaseResultEntity> targetRows = indexByCaseId(target.getId());
        List<EvalCompareVO.CaseDiff> diffs = new ArrayList<>();
        int regressed = 0;
        int fixed = 0;
        for (Map.Entry<Long, EvalCaseResultEntity> entry : baseRows.entrySet()) {
            EvalCaseResultEntity baseRow = entry.getValue();
            EvalCaseResultEntity targetRow = targetRows.get(entry.getKey());
            EvalCompareVO.CaseDiff diff = toDiff(baseRow, targetRow);
            if ("regressed".equals(diff.change())) {
                regressed++;
            } else if ("fixed".equals(diff.change())) {
                fixed++;
            }
            diffs.add(diff);
        }
        for (Map.Entry<Long, EvalCaseResultEntity> entry : targetRows.entrySet()) {
            if (!baseRows.containsKey(entry.getKey())) {
                diffs.add(toDiff(null, entry.getValue()));
            }
        }

        EvalCompareVO.Delta delta = new EvalCompareVO.Delta(
                intOf(target.getPassed()) - intOf(base.getPassed()),
                intOf(target.getFailed()) - intOf(base.getFailed()),
                intOf(target.getSkipped()) - intOf(base.getSkipped()),
                round(passRateOf(target) - passRateOf(base)),
                longOf(target.getTotalTokens()) - longOf(base.getTotalTokens()));
        return new EvalCompareVO(toBrief(base), toBrief(target), delta, diffs, regressed, fixed);
    }

    // ==================== 内部 ====================

    private EvalRunEntity loadRun(String evalRunId) {
        EvalRunEntity run = runMapper.selectById(parseId(evalRunId, "evalRunId"));
        if (run == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "评测批次不存在: " + evalRunId);
        }
        return run;
    }

    /**
     * 按 caseId 建索引。
     *
     * 用 LinkedHashMap 是为了让返回顺序稳定（按插入的 id 升序），
     * 否则前端每次刷新顺序可能变化，看回归列表时很乱。
     */
    private Map<Long, EvalCaseResultEntity> indexByCaseId(Long evalRunId) {
        List<EvalCaseResultEntity> rows = resultMapper.selectList(new LambdaQueryWrapper<EvalCaseResultEntity>()
                .eq(EvalCaseResultEntity::getEvalRunId, evalRunId)
                .orderByAsc(EvalCaseResultEntity::getId));
        Map<Long, EvalCaseResultEntity> index = new java.util.LinkedHashMap<>();
        for (EvalCaseResultEntity row : rows) {
            index.put(row.getCaseId(), row);
        }
        return index;
    }

    private EvalCompareVO.CaseDiff toDiff(EvalCaseResultEntity baseRow, EvalCaseResultEntity targetRow) {
        if (baseRow == null) {
            return new EvalCompareVO.CaseDiff(
                    String.valueOf(targetRow.getCaseId()), targetRow.getCaseName(), "onlyInTarget",
                    null, targetRow.getStatus(), null, Boolean.TRUE.equals(targetRow.getPassed()),
                    null, targetRow.getDurationMs(), null, targetRow.getTotalTokens(),
                    null, targetRow.getErrorMessage());
        }
        if (targetRow == null) {
            return new EvalCompareVO.CaseDiff(
                    String.valueOf(baseRow.getCaseId()), baseRow.getCaseName(), "onlyInBase",
                    baseRow.getStatus(), null, Boolean.TRUE.equals(baseRow.getPassed()), null,
                    baseRow.getDurationMs(), null, baseRow.getTotalTokens(), null,
                    baseRow.getErrorMessage(), null);
        }
        return new EvalCompareVO.CaseDiff(
                String.valueOf(baseRow.getCaseId()),
                targetRow.getCaseName() == null ? baseRow.getCaseName() : targetRow.getCaseName(),
                changeOf(baseRow, targetRow),
                baseRow.getStatus(), targetRow.getStatus(),
                Boolean.TRUE.equals(baseRow.getPassed()), Boolean.TRUE.equals(targetRow.getPassed()),
                baseRow.getDurationMs(), targetRow.getDurationMs(),
                baseRow.getTotalTokens(), targetRow.getTotalTokens(),
                baseRow.getErrorMessage(), targetRow.getErrorMessage());
    }

    /**
     * 判定单条用例的变化。
     *
     * skipped 单独归到 unchanged 之外：一条从 success 变 skipped（因为批次被中止）不算代码回归，
     * 但也不能说「没变化」——前端需要能把这两种情况分开显示。
     */
    private String changeOf(EvalCaseResultEntity baseRow, EvalCaseResultEntity targetRow) {
        boolean basePassed = Boolean.TRUE.equals(baseRow.getPassed());
        boolean targetPassed = Boolean.TRUE.equals(targetRow.getPassed());
        if (basePassed && !targetPassed) {
            return "regressed";
        }
        if (!basePassed && targetPassed) {
            return "fixed";
        }
        return "unchanged";
    }

    private EvalCompareVO.RunBrief toBrief(EvalRunEntity run) {
        return new EvalCompareVO.RunBrief(
                String.valueOf(run.getId()),
                String.valueOf(run.getDatasetId()),
                run.getTargetType(),
                run.getWorkflowVersion(),
                run.getStatus(),
                intOf(run.getTotal()),
                intOf(run.getPassed()),
                intOf(run.getFailed()),
                intOf(run.getSkipped()),
                passRateOf(run),
                longOf(run.getTotalTokens()),
                run.getStartedAt(),
                run.getEndedAt());
    }

    private double passRateOf(EvalRunEntity run) {
        int passed = intOf(run.getPassed());
        int failed = intOf(run.getFailed());
        int judged = passed + failed;
        return judged == 0 ? 0d : round((double) passed / judged);
    }

    private double round(double value) {
        return Math.round(value * 10000d) / 10000d;
    }

    private int intOf(Integer value) {
        return value == null ? 0 : value;
    }

    private long longOf(Long value) {
        return value == null ? 0L : value;
    }

    private void executeBatch(Long evalRunId, List<EvalCaseEntity> cases,
                              int maxFailures, Long userId,
                              Function<EvalCaseEntity, EvalCaseResultEntity> runner) {
        // 线程池线程没有请求上下文：既要补身份（工作流归属校验要用），也要补 traceId（日志要串起来）
        SecurityContext previous = SecurityContextHolder.getContext();
        String traceId = TraceIdContext.newTraceId();
        AtomicBoolean halted = new AtomicBoolean(false);
        int passed = 0;
        int failed = 0;
        int skipped = 0;
        long totalTokens = 0L;
        String haltedReason = null;

        try {
            SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(String.valueOf(userId), null, List.of()));
            TraceIdContext.bind(traceId);

            for (EvalCaseEntity evalCase : cases) {
                if (halted.get()) {
                    skipped++;
                    insertSkipped(evalRunId, evalCase, "已中止，未执行");
                    continue;
                }
                EvalCaseResultEntity row = runner.apply(evalCase);
                try {
                    resultMapper.insert(row);
                } catch (RuntimeException ex) {
                    // 单条明细写失败不允许拖垮整批：否则一条 SQL 问题会让批次停在 running，
                    // 前端就一直转圈。用例照常算失败，错误留在日志里。
                    log.error("评测用例结果写入失败 evalRunId={} caseId={}", evalRunId, evalCase.getId(), ex);
                    failed++;
                    continue;
                }
                if (Boolean.TRUE.equals(row.getPassed())) {
                    passed++;
                } else {
                    failed++;
                    if (maxFailures > 0 && failed >= maxFailures) {
                        halted.set(true);
                        haltedReason = "连续失败达到 " + maxFailures + " 条，已中止后续用例";
                    }
                }
                totalTokens += row.getTotalTokens() == null ? 0 : row.getTotalTokens();
            }
        } catch (RuntimeException ex) {
            // 批次本身炸了（不是单条用例失败）：必须把状态落到 failed，
            // 否则前端会永远转圈等一个不会到来的终态
            log.error("评测批次执行异常 evalRunId={} traceId={}", evalRunId, traceId, ex);
            haltedReason = "批次执行异常：" + ex.getMessage();
        } finally {
            SecurityContextHolder.setContext(previous);
            TraceIdContext.clear();
        }

        // 汇总回写必须自兜：线程池会吞掉 Runnable 抛出的异常，
        // 一旦这里炸掉，前端看到的永远是 running，排查时连一行日志都没有。
        try {
            EvalRunEntity finish = runMapper.selectById(evalRunId);
            if (finish == null) {
                log.warn("评测批次 {} 执行结束时已查不到记录，跳过汇总回写", evalRunId);
                return;
            }
            finish.setPassed(passed);
            finish.setFailed(failed);
            finish.setSkipped(skipped);
            finish.setTotalTokens(totalTokens);
            finish.setHaltedReason(haltedReason);
            finish.setEndedAt(LocalDateTime.now());
            // 一条都没跑成（例如第一批就抛异常）才算批次失败；有结果就是 success，好坏看 passRate
            finish.setStatus(passed + failed == 0 ? STATUS_FAILED : STATUS_SUCCESS);
            runMapper.updateById(finish);
        } catch (RuntimeException ex) {
            log.error("评测批次终态回写失败 evalRunId={} passed={} failed={} skipped={}",
                    evalRunId, passed, failed, skipped, ex);
        }
    }

    private EvalCaseResultEntity runOneCase(Long evalRunId, Long workflowId, EvalCaseEntity evalCase) {
        EvalCaseResultEntity row = new EvalCaseResultEntity();
        row.setEvalRunId(evalRunId);
        row.setCaseId(evalCase.getId());
        row.setCaseName(evalCase.getName());
        row.setCreatedAt(LocalDateTime.now());

        String traceId = TraceIdContext.newTraceId();
        row.setTraceId(traceId);
        Map<String, Object> runResult;
        try {
            runResult = workflowService.runWorkflow(String.valueOf(workflowId),
                    evalCase.getInput(), traceId, "eval-" + evalCase.getId(), null);
        } catch (BusinessException ex) {
            row.setStatus(STATUS_FAILED);
            row.setPassed(false);
            row.setErrorMessage(ex.getMessage());
            row.setScores(scorer.toJson(List.of(
                    new EvalScorer.Score("run", false, "工作流没能跑起来：" + ex.getMessage()))));
            return row;
        } catch (RuntimeException ex) {
            row.setStatus(STATUS_FAILED);
            row.setPassed(false);
            row.setErrorMessage("运行异常：" + ex.getMessage());
            return row;
        }

        String runStatus = str(runResult.get("status"), STATUS_FAILED);
        Long runTokens = totalTokens(runResult.get("usage"));
        Integer durationMs = intOrNull(runResult.get("durationMs"));
        JsonNode output = objectMapper.valueToTree(runResult.get("result"));
        row.setWorkflowRunId(parseLong(runResult.get("runId")));
        row.setDurationMs(durationMs);
        row.setTotalTokens(runTokens);
        row.setOutput(output);

        EvalScorer.Verdict verdict = scorer.evaluate(evalCase.getExpect(),
                new EvalScorer.Outcome(runStatus, output, durationMs, runTokens, null));
        row.setStatus(runStatus);
        row.setPassed(verdict.passed());
        row.setScores(scorer.toJson(verdict.scores()));
        if (!verdict.passed()) {
            row.setErrorMessage(verdict.summary());
        }
        return row;
    }

    /**
     * 跑一条插件用例：真实调用工具（写 plugin_invocation 流水）。
     *
     * 入参校验失败抛的是 BusinessException，这里刻意把它也折成
     * status=failed + error 的 Outcome，而不是直接判红：插件评测里
     * 「坏入参应该被挡住」本身就是一条要断言的预期，errorContains 靠它取错误文本。
     */
    private EvalCaseResultEntity runPluginCase(Long evalRunId, Long pluginId, String toolCode,
                                              EvalCaseEntity evalCase) {
        EvalCaseResultEntity row = new EvalCaseResultEntity();
        row.setEvalRunId(evalRunId);
        row.setCaseId(evalCase.getId());
        row.setCaseName(evalCase.getName());
        row.setCreatedAt(LocalDateTime.now());

        String traceId = TraceIdContext.newTraceId();
        row.setTraceId(traceId);
        String toolCallId = "eval-" + evalCase.getId();

        String status;
        JsonNode output;
        Integer durationMs;
        String error;
        try {
            ToolInvokeVO vo = pluginService.invokeTool(String.valueOf(pluginId), toolCode,
                    evalCase.getInput(), traceId, toolCallId, null);
            status = Boolean.TRUE.equals(vo.success()) ? STATUS_SUCCESS : STATUS_FAILED;
            output = objectMapper.valueToTree(vo.data());
            durationMs = vo.durationMs();
            error = vo.error();
        } catch (BusinessException ex) {
            status = STATUS_FAILED;
            output = null;
            durationMs = null;
            error = ex.getMessage();
        } catch (RuntimeException ex) {
            status = STATUS_FAILED;
            output = null;
            durationMs = null;
            error = "运行异常：" + ex.getMessage();
        }

        row.setStatus(status);
        row.setOutput(output);
        row.setDurationMs(durationMs);
        EvalScorer.Verdict verdict = scorer.evaluate(evalCase.getExpect(),
                new EvalScorer.Outcome(status, output, durationMs, null, error));
        row.setPassed(verdict.passed());
        row.setScores(scorer.toJson(verdict.scores()));
        if (!verdict.passed()) {
            row.setErrorMessage(verdict.summary());
        }
        return row;
    }

    private void insertSkipped(Long evalRunId, EvalCaseEntity evalCase, String reason) {
        EvalCaseResultEntity row = new EvalCaseResultEntity();
        row.setEvalRunId(evalRunId);
        row.setCaseId(evalCase.getId());
        row.setCaseName(evalCase.getName());
        row.setStatus(STATUS_SKIPPED);
        row.setPassed(false);
        row.setErrorMessage(reason);
        row.setCreatedAt(LocalDateTime.now());
        resultMapper.insert(row);
    }

    private int countCases(Long datasetId) {
        return Math.toIntExact(caseMapper.selectCount(new LambdaQueryWrapper<EvalCaseEntity>()
                .eq(EvalCaseEntity::getDatasetId, datasetId)));
    }

    private EvalDatasetEntity requireDataset(String datasetId) {
        EvalDatasetEntity dataset = datasetMapper.selectById(parseId(datasetId, "datasetId"));
        if (dataset == null || dataset.getDeletedAt() != null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "评测数据集不存在: " + datasetId);
        }
        Long userId = CurrentUserHolder.requireUserId();
        if (!userId.equals(dataset.getCreatedBy())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问该评测数据集");
        }
        return dataset;
    }

    private void validateCase(CreateEvalCaseRequestDTO request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "用例不能为空");
        }
        if (request.name() == null || request.name().isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "用例名称不能为空");
        }
        if (request.input() == null || !request.input().isObject()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "用例入参必须是 JSON 对象");
        }
        if (request.expect() == null || !request.expect().isObject() || request.expect().isEmpty()) {
            // 没断言的用例只会制造假绿，直接挡在入库前
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "用例必须配置至少一条断言（statusEquals / contains / maxDurationMs ...）");
        }
    }

    private EvalCaseEntity buildCase(Long datasetId, CreateEvalCaseRequestDTO request) {
        EvalCaseEntity entity = new EvalCaseEntity();
        entity.setDatasetId(datasetId);
        entity.setName(request.name().trim());
        entity.setInput(request.input());
        entity.setExpect(request.expect());
        entity.setTags(request.tags());
        entity.setEnabled(true);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(entity.getCreatedAt());
        return entity;
    }

    private EvalCaseVO toCaseVO(EvalCaseEntity entity) {
        return new EvalCaseVO(String.valueOf(entity.getId()), entity.getName(), entity.getInput(),
                entity.getExpect(), entity.getTags(), !Boolean.FALSE.equals(entity.getEnabled()),
                entity.getCreatedAt());
    }

    private EvalRunVO toRunVO(EvalRunEntity run) {
        int done = run.getPassed() + run.getFailed();
        double passRate = done == 0 ? 0d : (double) run.getPassed() / done;
        return new EvalRunVO(
                String.valueOf(run.getId()),
                String.valueOf(run.getDatasetId()),
                run.getTargetType(),
                run.getWorkflowId() == null ? null : String.valueOf(run.getWorkflowId()),
                run.getPluginId() == null ? null : String.valueOf(run.getPluginId()),
                run.getToolCode(),
                run.getWorkflowVersion(),
                run.getStatus(),
                run.getTotal(),
                run.getPassed(),
                run.getFailed(),
                run.getSkipped(),
                Math.round(passRate * 10000d) / 10000d,
                run.getTotalTokens() == null ? 0L : run.getTotalTokens(),
                run.getHaltedReason(),
                run.getStartedAt(),
                run.getEndedAt());
    }

    /**
     * 对外 id 一律字符串雪花。这里不引别的模块的 Ids：跨模块 import 会破坏包结构约束，
     * 而且这个转换只有两个分支，抄一份比引依赖便宜。
     */
    private Long parseId(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, field + " 不能为空");
        }
        try {
            long value = Long.parseLong(raw.trim());
            if (value <= 0) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, field + " 必须是正整数");
            }
            return value;
        } catch (NumberFormatException ex) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, field + " 必须是数字字符串");
        }
    }

    private String str(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    private Integer intOrNull(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }

    private Long parseLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Long.valueOf(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private Long totalTokens(Object usage) {
        if (!(usage instanceof Map<?, ?> map)) {
            return 0L;
        }
        Object total = map.get("totalTokens");
        if (total instanceof Number number) {
            return number.longValue();
        }
        if (total instanceof String text) {
            try {
                return Long.valueOf(text.trim());
            } catch (NumberFormatException ignored) {
                return 0L;
            }
        }
        return 0L;
    }
}
