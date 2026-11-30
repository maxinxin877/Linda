package com.minicoze.server.evaluation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.minicoze.server.agent.entity.AgentEntity;
import com.minicoze.server.agent.mapper.AgentMapper;
import com.minicoze.server.agent.entity.AgentVersionEntity;
import com.minicoze.server.agent.mapper.AgentVersionMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.evaluation.dto.CreateExperimentDTO;
import com.minicoze.server.evaluation.entity.EvalDataset;
import com.minicoze.server.evaluation.entity.EvalEvaluator;
import com.minicoze.server.evaluation.entity.EvalExperiment;
import com.minicoze.server.evaluation.entity.EvalExperimentItem;
import com.minicoze.server.evaluation.entity.EvalExperimentScore;
import com.minicoze.server.evaluation.entity.EvalDatasetItem;
import com.minicoze.server.evaluation.mapper.ApiEvalDatasetItemMapper;
import com.minicoze.server.evaluation.mapper.ApiEvalDatasetMapper;
import com.minicoze.server.evaluation.mapper.ApiEvalEvaluatorMapper;
import com.minicoze.server.evaluation.mapper.ApiEvalExperimentItemMapper;
import com.minicoze.server.evaluation.mapper.ApiEvalExperimentMapper;
import com.minicoze.server.evaluation.mapper.ApiEvalExperimentScoreMapper;
import com.minicoze.server.evaluation.service.EvalExperimentService;
import com.minicoze.server.evaluation.support.ParseSupport;
import com.minicoze.server.evaluation.vo.EvalReportVO;
import com.minicoze.server.evaluation.vo.EvaluatorVO;
import com.minicoze.server.evaluation.vo.ExperimentDetailVO;
import com.minicoze.server.evaluation.vo.ExperimentVO;
import com.minicoze.server.openapi.vo.PageResponseVO;
import com.minicoze.server.security.CurrentUserHolder;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 实验与报告实现。
 *
 * <p>发起实验只做校验与落库，真正执行交给 {@link EvalExecutionEngine} 异步跑：
 * 一条数据要真实调一次模型，批量必然分钟级，同步跑必然超时。
 */
@Service
public class EvalExperimentServiceImpl implements EvalExperimentService {

    private static final int MAX_PAGE_SIZE = 100;
    /** 报告里「最差条目」取前几条 */
    private static final int WORST_LIMIT = 10;
    private static final String STATUS_QUEUED = "queued";
    private static final String STATUS_SCORED = "scored";

    private final ApiEvalExperimentMapper experimentMapper;
    private final ApiEvalExperimentItemMapper experimentItemMapper;
    private final ApiEvalExperimentScoreMapper scoreMapper;
    private final ApiEvalDatasetMapper datasetMapper;
    private final ApiEvalDatasetItemMapper datasetItemMapper;
    private final ApiEvalEvaluatorMapper evaluatorMapper;
    private final AgentMapper agentMapper;
    private final AgentVersionMapper agentVersionMapper;
    private final EvalExecutionEngine executionEngine;

    public EvalExperimentServiceImpl(ApiEvalExperimentMapper experimentMapper,
                                     ApiEvalExperimentItemMapper experimentItemMapper,
                                     ApiEvalExperimentScoreMapper scoreMapper,
                                     ApiEvalDatasetMapper datasetMapper,
                                     ApiEvalDatasetItemMapper datasetItemMapper,
                                     ApiEvalEvaluatorMapper evaluatorMapper,
                                     AgentMapper agentMapper,
                                     AgentVersionMapper agentVersionMapper,
                                     EvalExecutionEngine executionEngine) {
        this.experimentMapper = experimentMapper;
        this.experimentItemMapper = experimentItemMapper;
        this.scoreMapper = scoreMapper;
        this.datasetMapper = datasetMapper;
        this.datasetItemMapper = datasetItemMapper;
        this.evaluatorMapper = evaluatorMapper;
        this.agentMapper = agentMapper;
        this.agentVersionMapper = agentVersionMapper;
        this.executionEngine = executionEngine;
    }

    @Override
    public Created create(CreateExperimentDTO dto) {
        Long userId = CurrentUserHolder.requireUserId();

        EvalDataset dataset = requireOwnedDataset(dto.datasetId(), userId);
        AgentEntity agent = requireRunnableAgent(dto.agentId(), userId);
        Long publishedVersionId = resolvePublishedVersion(dto.publishedVersionId(), agent);
        Long caseId = resolveCase(dto.caseId(), dataset.getId());
        List<EvalEvaluator> evaluators = requireOwnedEvaluators(dto.evaluatorIds(), userId);

        long itemCount = caseId == null ? datasetItemMapper.countByDataset(dataset.getId()) : 1;
        if (itemCount == 0) {
            // 空集跑出来的实验没有意义，早点拦住比让用户等一轮更快
            throw new BusinessException(ErrorCode.PARAM_INVALID, "评测集还没有数据，先添加条目");
        }

        EvalExperiment experiment = new EvalExperiment();
        experiment.setUserId(userId);
        experiment.setDatasetId(dataset.getId());
        experiment.setAgentId(agent.getId());
        experiment.setPublishedVersionId(publishedVersionId);
        experiment.setCaseId(caseId);
        experiment.setName(dto.name() == null || dto.name().isBlank()
                ? dataset.getName() : dto.name().trim());
        experiment.setStatus(STATUS_QUEUED);
        experiment.setDatasetName(dataset.getName());
        experiment.setAgentName(agent.getName());
        experiment.setEvaluatorIds(evaluators.stream()
                .map(e -> String.valueOf(e.getId()))
                .collect(Collectors.joining(",")));
        experiment.setTotalItems((int) itemCount);
        experiment.setScoredItems(0);
        experiment.setFailedItems(0);
        experiment.setCreatedAt(LocalDateTime.now());
        experimentMapper.insert(experiment);

        // 落库成功后再提交，避免引擎跑起来时读不到记录
        executionEngine.submit(experiment.getId());
        return new Created(String.valueOf(experiment.getId()), STATUS_QUEUED);
    }

    private Long resolvePublishedVersion(String rawVersionId, AgentEntity agent) {
        Long current = agent.getPublishedVersionId();
        if (current == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Agent 尚未发布");
        }
        Long requested = rawVersionId == null || rawVersionId.isBlank()
                ? current : ParseSupport.parseId(rawVersionId, "publishedVersionId");
        if (!current.equals(requested)) {
            throw new BusinessException(ErrorCode.AGENT_DRAFT_CONFLICT, "发布版本已变化，请刷新后重试");
        }
        AgentVersionEntity version = agentVersionMapper.selectByVersionId(agent.getId(), requested);
        if (version == null || !"PUBLISHED".equals(version.getVersionType())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "发布版本不存在");
        }
        return requested;
    }

    private Long resolveCase(String rawCaseId, Long datasetId) {
        if (rawCaseId == null || rawCaseId.isBlank()) return null;
        Long caseId = ParseSupport.parseId(rawCaseId, "caseId");
        EvalDatasetItem item = datasetItemMapper.selectById(caseId);
        if (item == null || !datasetId.equals(item.getDatasetId()) || item.getDeletedAt() != null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "评测用例不存在或不属于该评测集");
        }
        return caseId;
    }

    @Override
    public PageResponseVO<ExperimentVO> list(int page, int pageSize,
                                             String datasetId, String agentId) {
        Long userId = CurrentUserHolder.requireUserId();
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);

        LambdaQueryWrapper<EvalExperiment> wrapper = new LambdaQueryWrapper<EvalExperiment>()
                .eq(EvalExperiment::getUserId, userId)
                .orderByDesc(EvalExperiment::getCreatedAt);
        if (datasetId != null && !datasetId.isBlank()) {
            wrapper.eq(EvalExperiment::getDatasetId, ParseSupport.parseId(datasetId, "datasetId"));
        }
        if (agentId != null && !agentId.isBlank()) {
            wrapper.eq(EvalExperiment::getAgentId, ParseSupport.parseId(agentId, "agentId"));
        }
        Page<EvalExperiment> result = experimentMapper.selectPage(new Page<>(safePage, safeSize), wrapper);
        List<ExperimentVO> list = result.getRecords().stream()
                .map(this::toVO)
                .collect(Collectors.toList());
        return new PageResponseVO<>(list, result.getTotal(), safePage, safeSize);
    }

    @Override
    public ExperimentDetailVO detail(Long experimentId) {
        EvalExperiment experiment = requireOwned(experimentId);
        List<EvalExperimentItem> items = loadItems(experimentId);
        Map<Long, List<EvalExperimentScore>> scoresByItem = loadScores(experimentId).stream()
                .collect(Collectors.groupingBy(EvalExperimentScore::getExperimentItemId));

        List<ExperimentDetailVO.ItemVO> itemVOs = new ArrayList<>(items.size());
        for (EvalExperimentItem item : items) {
            List<ExperimentDetailVO.ScoreVO> scoreVOs = scoresByItem
                    .getOrDefault(item.getId(), List.of()).stream()
                    .map(this::toScoreVO)
                    .collect(Collectors.toList());
            itemVOs.add(new ExperimentDetailVO.ItemVO(
                    String.valueOf(item.getId()),
                    item.getInput(),
                    item.getExpectedOutput(),
                    item.getActualOutput(),
                    item.getStatus(),
                    item.getDurationMs(),
                    item.getTokens(),
                    item.getTraceId(),
                    item.getErrorCode(),
                    item.getErrorMessage(),
                    scoreVOs));
        }

        return new ExperimentDetailVO(
                String.valueOf(experiment.getId()),
                experiment.getName(),
                String.valueOf(experiment.getDatasetId()),
                experiment.getDatasetName(),
                String.valueOf(experiment.getAgentId()),
                experiment.getPublishedVersionId() == null ? null : String.valueOf(experiment.getPublishedVersionId()),
                publishedVersionNo(experiment.getAgentId(), experiment.getPublishedVersionId()),
                experiment.getCaseId() == null ? null : String.valueOf(experiment.getCaseId()),
                experiment.getAgentName(),
                splitIds(experiment.getEvaluatorIds()),
                experiment.getStatus(),
                nz(experiment.getTotalItems()),
                nz(experiment.getScoredItems()),
                nz(experiment.getFailedItems()),
                experiment.getAverageScore(),
                experiment.getErrorMessage(),
                experiment.getStartedAt(),
                experiment.getFinishedAt(),
                itemVOs);
    }

    @Override
    public EvalReportVO report(Long experimentId) {
        EvalExperiment experiment = requireOwned(experimentId);
        List<EvalExperimentItem> items = loadItems(experimentId);
        List<EvalExperimentScore> scores = loadScores(experimentId);
        Map<Long, List<EvalExperimentScore>> scoresByItem = scores.stream()
                .collect(Collectors.groupingBy(EvalExperimentScore::getExperimentItemId));

        // ---- 每个评估器的横向汇总 ----
        Map<String, List<EvalExperimentScore>> byEvaluator = scores.stream()
                .collect(Collectors.groupingBy(s -> s.getEvaluatorName() == null ? "-" : s.getEvaluatorName(),
                        LinkedHashMap::new, Collectors.toList()));
        List<EvalReportVO.EvaluatorSummary> evaluatorSummaries = new ArrayList<>();
        for (Map.Entry<String, List<EvalExperimentScore>> entry : byEvaluator.entrySet()) {
            List<EvalExperimentScore> rows = entry.getValue();
            long scored = rows.stream().filter(s -> STATUS_SCORED.equals(s.getStatus())).count();
            long failed = rows.size() - scored;
            BigDecimal avg = normalizeAverage(rows);
            evaluatorSummaries.add(new EvalReportVO.EvaluatorSummary(
                    rows.get(0).getEvaluatorId() == null ? null : String.valueOf(rows.get(0).getEvaluatorId()),
                    entry.getKey(),
                    rows.get(0).getEvaluatorType(),
                    avg,
                    (int) scored,
                    (int) failed));
        }

        EvalReportVO.Summary summary = new EvalReportVO.Summary(
                nz(experiment.getTotalItems()),
                nz(experiment.getScoredItems()),
                nz(experiment.getFailedItems()),
                experiment.getAverageScore(),
                evaluatorSummaries);

        // ---- 失败条目：优先展示 ----
        List<EvalReportVO.ItemBrief> failedItems = items.stream()
                .filter(i -> !STATUS_SCORED.equals(i.getStatus()))
                .map(i -> toBrief(i, scoresByItem.getOrDefault(i.getId(), List.of())))
                .collect(Collectors.toList());

        // ---- 最差条目：按归一化最低分升序 ----
        List<EvalReportVO.ItemBrief> worstItems = items.stream()
                .filter(i -> STATUS_SCORED.equals(i.getStatus()))
                .map(i -> toBrief(i, scoresByItem.getOrDefault(i.getId(), List.of())))
                .filter(b -> b.minNormalizedScore() != null)
                .sorted(Comparator.comparing(EvalReportVO.ItemBrief::minNormalizedScore))
                .limit(WORST_LIMIT)
                .collect(Collectors.toList());

        return new EvalReportVO(
                String.valueOf(experiment.getId()),
                experiment.getName(),
                experiment.getDatasetName(),
                experiment.getAgentName(),
                experiment.getStatus(),
                experiment.getFinishedAt(),
                summary,
                worstItems,
                failedItems);
    }

    // ==================== 校验 ====================

    private EvalDataset requireOwnedDataset(String rawId, Long userId) {
        Long datasetId = ParseSupport.parseId(rawId, "datasetId");
        EvalDataset dataset = datasetMapper.selectById(datasetId);
        if (dataset == null || dataset.getDeletedAt() != null
                || !userId.equals(dataset.getUserId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "评测集不存在");
        }
        return dataset;
    }

    /**
     * 评测对象必须是当前用户的、已发布的智能体。
     *
     * <p>要求「已发布」而不是「草稿」：草稿的配置随时会变，
     * 拿草稿跑出来的分数第二天对不上，没法当回归基线用。
     */
    private AgentEntity requireRunnableAgent(String rawId, Long userId) {
        Long agentId = ParseSupport.parseId(rawId, "agentId");
        AgentEntity agent = agentMapper.selectById(agentId);
        if (agent == null || agent.getDeletedAt() != null
                || !userId.equals(agent.getCreatedBy())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "智能体不存在");
        }
        if (!"PUBLISHED".equals(agent.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "智能体尚未发布，不能用于评测");
        }
        return agent;
    }

    /** 评估器必须全部属于当前用户；有一个不满足就整体拒绝，不静默跳过 */
    private List<EvalEvaluator> requireOwnedEvaluators(List<String> rawIds, Long userId) {
        List<Long> ids = new ArrayList<>();
        for (String raw : rawIds) {
            ids.add(ParseSupport.parseId(raw, "evaluatorIds"));
        }
        List<EvalEvaluator> evaluators = evaluatorMapper.selectList(
                new LambdaQueryWrapper<EvalEvaluator>()
                        .in(EvalEvaluator::getId, ids)
                        .isNull(EvalEvaluator::getDeletedAt));
        if (evaluators.size() != ids.size()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "有评估器不存在或已被删除");
        }
        for (EvalEvaluator evaluator : evaluators) {
            if (!userId.equals(evaluator.getUserId())) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "评估器不存在");
            }
        }
        // 按用户传入的顺序执行，报告里的评估器顺序才稳定
        Map<Long, EvalEvaluator> byId = evaluators.stream()
                .collect(Collectors.toMap(EvalEvaluator::getId, e -> e));
        List<EvalEvaluator> ordered = new ArrayList<>(ids.size());
        for (Long id : ids) {
            ordered.add(byId.get(id));
        }
        return ordered;
    }

    private EvalExperiment requireOwned(Long experimentId) {
        Long userId = CurrentUserHolder.requireUserId();
        EvalExperiment experiment = experimentMapper.selectById(experimentId);
        if (experiment == null || !userId.equals(experiment.getUserId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "实验不存在");
        }
        return experiment;
    }

    // ==================== 查询与转换 ====================

    private List<EvalExperimentItem> loadItems(Long experimentId) {
        return experimentItemMapper.selectList(
                new LambdaQueryWrapper<EvalExperimentItem>()
                        .eq(EvalExperimentItem::getExperimentId, experimentId)
                        .orderByAsc(EvalExperimentItem::getId));
    }

    private List<EvalExperimentScore> loadScores(Long experimentId) {
        return scoreMapper.selectList(
                new LambdaQueryWrapper<EvalExperimentScore>()
                        .eq(EvalExperimentScore::getExperimentId, experimentId)
                        .orderByAsc(EvalExperimentScore::getId));
    }

    private ExperimentVO toVO(EvalExperiment e) {
        return new ExperimentVO(
                String.valueOf(e.getId()),
                e.getName(),
                String.valueOf(e.getDatasetId()),
                e.getDatasetName(),
                String.valueOf(e.getAgentId()),
                e.getPublishedVersionId() == null ? null : String.valueOf(e.getPublishedVersionId()),
                e.getCaseId() == null ? null : String.valueOf(e.getCaseId()),
                e.getAgentName(),
                splitIds(e.getEvaluatorIds()),
                e.getStatus(),
                nz(e.getTotalItems()),
                nz(e.getScoredItems()),
                nz(e.getFailedItems()),
                e.getAverageScore(),
                e.getErrorMessage(),
                e.getStartedAt(),
                e.getFinishedAt(),
                e.getCreatedAt());
    }

    /**
     * 把发布版本 ID 换成版本号（如 3 对应 v3），供前端展示。
     *
     * <p>19 位雪花 ID 对用户没有意义，页面上显示「发布版本 2127425721244184577」
     * 没人看得懂。版本号是业务语义（v3 = 第 3 次发布）。
     *
     * <p>查不到就返回 null，不抛错：老实验的版本记录可能已删，
     * 这时候显示「—」比让整个详情接口失败合理。
     */
    private Integer publishedVersionNo(Long agentId, Long publishedVersionId) {
        if (agentId == null || publishedVersionId == null) {
            return null;
        }
        AgentVersionEntity version = agentVersionMapper.selectByVersionId(agentId, publishedVersionId);
        return version == null ? null : version.getVersionNo();
    }

    private ExperimentDetailVO.ScoreVO toScoreVO(EvalExperimentScore s) {
        EvaluatorVO.ScoreRange range = (s.getScoreMin() == null && s.getScoreMax() == null)
                ? null : new EvaluatorVO.ScoreRange(s.getScoreMin(), s.getScoreMax());
        return new ExperimentDetailVO.ScoreVO(
                s.getEvaluatorId() == null ? null : String.valueOf(s.getEvaluatorId()),
                s.getEvaluatorName(),
                s.getEvaluatorType(),
                s.getScore(),
                range,
                s.getReason(),
                s.getStatus(),
                s.getErrorMessage());
    }

    private EvalReportVO.ItemBrief toBrief(EvalExperimentItem item, List<EvalExperimentScore> scores) {
        List<EvalReportVO.ScoreBrief> briefs = scores.stream()
                .map(s -> new EvalReportVO.ScoreBrief(
                        s.getEvaluatorName(),
                        s.getScore(),
                        s.getScoreMin(),
                        s.getScoreMax(),
                        s.getReason(),
                        s.getStatus()))
                .collect(Collectors.toList());
        // 这一条里最低的归一化分：报告按它升序排，最差的排最前
        BigDecimal min = scores.stream()
                .filter(s -> STATUS_SCORED.equals(s.getStatus()) && s.getScore() != null)
                .map(this::normalize)
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .orElse(null);
        return new EvalReportVO.ItemBrief(
                String.valueOf(item.getId()),
                item.getInput(),
                item.getActualOutput(),
                item.getStatus(),
                item.getErrorCode(),
                item.getErrorMessage(),
                min,
                briefs);
    }

    /** 原始分 → 0~1；区间非法时返回 null 而不是猜 */
    private BigDecimal normalize(EvalExperimentScore score) {
        BigDecimal min = score.getScoreMin() == null ? BigDecimal.ZERO : score.getScoreMin();
        BigDecimal max = score.getScoreMax() == null ? BigDecimal.ONE : score.getScoreMax();
        BigDecimal span = max.subtract(min);
        if (span.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        return score.getScore().subtract(min).divide(span, 4, RoundingMode.HALF_UP);
    }

    /** 一组评估结果的归一化平均；没有成功行时返回 null */
    private BigDecimal normalizeAverage(List<EvalExperimentScore> rows) {
        double sum = 0;
        int count = 0;
        for (EvalExperimentScore row : rows) {
            if (!STATUS_SCORED.equals(row.getStatus()) || row.getScore() == null) {
                continue;
            }
            BigDecimal value = normalize(row);
            if (value != null) {
                sum += value.doubleValue();
                count++;
            }
        }
        return count == 0 ? null
                : BigDecimal.valueOf(sum / count).setScale(4, RoundingMode.HALF_UP);
    }

    private List<String> splitIds(String joined) {
        if (joined == null || joined.isBlank()) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        for (String part : joined.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                ids.add(trimmed);
            }
        }
        return ids;
    }

    private int nz(Integer value) {
        return value == null ? 0 : value;
    }
}


