package com.minicoze.server.evaluation.service.impl;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.config.WorkflowExecutorConfig;
import com.minicoze.server.evaluation.entity.EvalDatasetItem;
import com.minicoze.server.evaluation.entity.EvalEvaluator;
import com.minicoze.server.evaluation.entity.EvalExperiment;
import com.minicoze.server.evaluation.entity.EvalExperimentItem;
import com.minicoze.server.evaluation.entity.EvalExperimentScore;
import com.minicoze.server.evaluation.evaluator.CodeEvaluatorRunner;
import com.minicoze.server.evaluation.evaluator.ModelEvaluatorRunner;
import com.minicoze.server.evaluation.evaluator.ScoreRanges;
import com.minicoze.server.evaluation.mapper.ApiEvalDatasetItemMapper;
import com.minicoze.server.evaluation.mapper.ApiEvalEvaluatorMapper;
import com.minicoze.server.evaluation.mapper.ApiEvalExperimentItemMapper;
import com.minicoze.server.evaluation.mapper.ApiEvalExperimentMapper;
import com.minicoze.server.evaluation.mapper.ApiEvalExperimentScoreMapper;
import com.minicoze.server.evaluation.support.ParseSupport;
import com.minicoze.server.openapi.AgentSseFrame;
import com.minicoze.server.openapi.dto.RunRequestDTO;
import com.minicoze.server.openapi.service.AgentRunService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 实验执行引擎：把「评测集 × 智能体 × 评估器」跑成一份带分数的结果。
 *
 * <p><b>为什么异步</b>：一条数据要真实调一次模型，秒级耗时；几十上百条必然分钟级。
 * 同步跑会让 HTTP 请求超时，前端也没法显示进度。
 *
 * <p><b>为什么用 workflowExecutor</b>：这是项目里为「长任务」准备的池
 * （core 5 / max 10 / queue 50，带 traceId 透传与 CallerRuns 背压）。
 * 评测单条就是一次 LLM 调用，性质与工作流节点一致。
 *
 * <p><b>失败分两层，不要混</b>：
 * <ul>
 *   <li>条目级 {@code failed}：智能体调用超时/上游失败 —— 这一条没有任何评估结果</li>
 *   <li>评估结果级 {@code failed}：智能体答出来了，但某个评估器自己报错 ——
 *       同一条目下的其他评估器照常出分</li>
 * </ul>
 * 把两者压成一个状态，会让「模型答得好但打分脚本写错了」看起来像「模型答不出来」。
 *
 * <p><b>与对外的区别</b>：评测走 {@code AgentRunService} 的内部通道，
 * 用发起实验时那个用户的身份，不绑定 API Key、不消耗任何 Key 配额。
 * 测评是控制台功能，不是对外调用行为。
 */
@Component
public class EvalExecutionEngine {

    private static final Logger log = LoggerFactory.getLogger(EvalExecutionEngine.class);

    /** 条目状态（智能体调用维度） */
    private static final String ITEM_SCORED = "scored";
    private static final String ITEM_FAILED = "failed";

    /** 实验终态 */
    private static final String EXP_SUCCEEDED = "succeeded";
    private static final String EXP_PARTIAL = "partial";
    private static final String EXP_FAILED = "failed";

    private final ThreadPoolTaskExecutor workflowExecutor;
    private final ApiEvalExperimentMapper experimentMapper;
    private final ApiEvalExperimentItemMapper experimentItemMapper;
    private final ApiEvalExperimentScoreMapper scoreMapper;
    private final ApiEvalDatasetItemMapper datasetItemMapper;
    private final ApiEvalEvaluatorMapper evaluatorMapper;
    private final AgentRunService agentRunService;
    private final ModelEvaluatorRunner modelRunner;
    private final CodeEvaluatorRunner codeRunner;
    private final ObjectMapper objectMapper;
    /** 单条评测的超时；给了默认值，避免上游卡死把整个实验拖成僵尸 */
    private final int itemTimeoutSeconds;

    public EvalExecutionEngine(
            @Qualifier(WorkflowExecutorConfig.WORKFLOW_EXECUTOR) ThreadPoolTaskExecutor workflowExecutor,
            ApiEvalExperimentMapper experimentMapper,
            ApiEvalExperimentItemMapper experimentItemMapper,
            ApiEvalExperimentScoreMapper scoreMapper,
            ApiEvalDatasetItemMapper datasetItemMapper,
            ApiEvalEvaluatorMapper evaluatorMapper,
            AgentRunService agentRunService,
            ModelEvaluatorRunner modelRunner,
            CodeEvaluatorRunner codeRunner,
            ObjectMapper objectMapper,
            @Value("${minicoze.eval.item-timeout-seconds:120}") int itemTimeoutSeconds) {
        this.workflowExecutor = workflowExecutor;
        this.experimentMapper = experimentMapper;
        this.experimentItemMapper = experimentItemMapper;
        this.scoreMapper = scoreMapper;
        this.datasetItemMapper = datasetItemMapper;
        this.evaluatorMapper = evaluatorMapper;
        this.agentRunService = agentRunService;
        this.modelRunner = modelRunner;
        this.codeRunner = codeRunner;
        this.objectMapper = objectMapper;
        this.itemTimeoutSeconds = itemTimeoutSeconds;
    }

    /**
     * 提交执行，立即返回。
     *
     * <p>池满时由调用线程直接执行（CallerRunsPolicy）——
     * 宁可让发起实验的请求慢一点，也不静默丢掉任务：
     * 丢了之后实验永远停在 queued，前端会无限轮询。
     */
    public void submit(Long experimentId) {
        workflowExecutor.execute(() -> runSafely(experimentId));
    }

    private void runSafely(Long experimentId) {
        try {
            run(experimentId);
        } catch (Throwable ex) {
            // 引擎自身出错也要把实验推进到终态，否则前端一直转
            log.error("[eval] 实验执行异常 experimentId={} reason={}",
                    experimentId, ex.toString(), ex);
            try {
                experimentMapper.finish(experimentId, EXP_FAILED, 0, 0, null,
                        ParseSupport.truncate("执行异常：" + ex.getClass().getSimpleName(), 500));
            } catch (Exception ignored) {
                log.error("[eval] 收尾也失败了 experimentId={}", experimentId);
            }
        }
    }

    private void run(Long experimentId) {
        EvalExperiment experiment = experimentMapper.selectById(experimentId);
        if (experiment == null) {
            log.warn("[eval] 实验不存在，跳过 experimentId={}", experimentId);
            return;
        }
        // 原子抢占：只允许从 queued 进入 running，重复提交不会跑两遍
        if (experimentMapper.markRunning(experimentId) == 0) {
            log.warn("[eval] 实验已被接管或已开始，跳过 experimentId={}", experimentId);
            return;
        }

        List<EvalDatasetItem> items = loadItems(experiment);
        if (items.isEmpty()) {
            experimentMapper.finish(experimentId, EXP_FAILED, 0, 0, null, "评测集没有条目");
            return;
        }
        List<EvalEvaluator> evaluators = loadEvaluators(experiment.getEvaluatorIds());
        if (evaluators.isEmpty()) {
            experimentMapper.finish(experimentId, EXP_FAILED, 0, 0, null, "评估器已全部被删除");
            return;
        }

        List<EvalExperimentItem> itemRows = new ArrayList<>();
        List<EvalExperimentScore> scoreRows = new ArrayList<>();
        int scored = 0;
        int failed = 0;

        for (EvalDatasetItem item : items) {
            // 逐条独立处理：一条失败不能打断整批
            EvalExperimentItem row = evaluateOne(experiment, item, evaluators, scoreRows);
            itemRows.add(row);
            if (ITEM_SCORED.equals(row.getStatus())) {
                scored++;
            } else {
                failed++;
            }
        }

        // 先落明细再改状态：中途崩了，前端看到的至少是「running + 已有明细」
        if (!itemRows.isEmpty()) {
            experimentItemMapper.insertBatch(itemRows);
        }
        if (!scoreRows.isEmpty()) {
            scoreMapper.insertBatch(scoreRows);
        }

        BigDecimal average = averageOf(scoreRows);
        String terminal = scored == 0 && failed > 0 ? EXP_FAILED
                : failed == 0 ? EXP_SUCCEEDED
                : EXP_PARTIAL;
        experimentMapper.finish(experimentId, terminal, scored, failed, average, null);

        log.info("[eval] 实验完成 experimentId={} status={} total={} scored={} failed={} avg={}",
                experimentId, terminal, items.size(), scored, failed, average);
    }

    /**
     * 跑单条：调智能体 → 落一条明细 → 逐个评估器打分。
     *
     * <p>评估结果直接写进 {@code scoreRows}（由调用方统一批量插入），
     * 避免每条都发一次 insert。
     */
    private EvalExperimentItem evaluateOne(EvalExperiment experiment,
                                           EvalDatasetItem item,
                                           List<EvalEvaluator> evaluators,
                                           List<EvalExperimentScore> scoreRows) {
        EvalExperimentItem row = new EvalExperimentItem();
        // 必须自己生成：走的是自定义批量 INSERT，MyBatis-Plus 的 @TableId(ASSIGN_ID)
        // 只在 BaseMapper.insert() 时生效，批量 SQL 里不会补 ID
        row.setId(IdWorker.getId());
        row.setExperimentId(experiment.getId());
        row.setItemId(item.getId());
        row.setInput(item.getInput());
        row.setExpectedOutput(item.getExpectedOutput());
        row.setCreatedAt(LocalDateTime.now());

        long startedAt = System.currentTimeMillis();
        Answer answer;
        try {
            answer = callAgent(experiment.getUserId(), experiment.getAgentId(),
                    experiment.getPublishedVersionId(), item.getInput());
            row.setActualOutput(ParseSupport.truncate(answer.content(), 20000));
            row.setTokens(answer.totalTokens());
            row.setTraceId(answer.traceId());
            row.setStatus(ITEM_SCORED);
        } catch (Exception ex) {
            row.setStatus(ITEM_FAILED);
            row.setErrorCode("50000");
            row.setErrorMessage(ParseSupport.truncate(ex.getMessage(), 500));
            row.setDurationMs((int) (System.currentTimeMillis() - startedAt));
            log.warn("[eval] 条目执行失败 experimentId={} itemId={} reason={}",
                    experiment.getId(), item.getId(), ex.getMessage());
            // 智能体都没答出来，评估器无从打分，直接返回，不产生 score 行
            return row;
        }
        row.setDurationMs((int) (System.currentTimeMillis() - startedAt));

        for (EvalEvaluator evaluator : evaluators) {
            scoreRows.add(scoreOne(experiment, row, evaluator, item, answer.content()));
        }
        return row;
    }

    /**
     * 单个评估器打分。任何异常都转成该评估结果的 {@code failed}，不往外抛 ——
     * 一个评估器写错不该让整条作废。
     */
    private EvalExperimentScore scoreOne(EvalExperiment experiment,
                                         EvalExperimentItem itemRow,
                                         EvalEvaluator evaluator,
                                         EvalDatasetItem item,
                                         String actualOutput) {
        EvalExperimentScore row = new EvalExperimentScore();
        row.setId(IdWorker.getId());
        row.setExperimentId(experiment.getId());
        // 关联到刚生成的条目行 ID：这一列是 NOT NULL，且报告按它分组
        row.setExperimentItemId(itemRow.getId());
        row.setEvaluatorId(evaluator.getId());
        row.setEvaluatorName(evaluator.getName());
        row.setEvaluatorType(evaluator.getType());
        row.setCreatedAt(LocalDateTime.now());

        BigDecimal defaultMin = "code".equals(evaluator.getType())
                ? BigDecimal.ZERO : BigDecimal.ZERO;
        BigDecimal defaultMax = "code".equals(evaluator.getType())
                ? BigDecimal.ONE : BigDecimal.valueOf(100);

        Map<String, Object> config = evaluator.getConfig() == null ? Map.of() : evaluator.getConfig();
        BigDecimal[] range;
        try {
            range = ScoreRanges.of(config, defaultMin, defaultMax);
        } catch (IllegalArgumentException ex) {
            row.setStatus(ITEM_FAILED);
            row.setErrorMessage(ParseSupport.truncate(ex.getMessage(), 500));
            return row;
        }
        row.setScoreMin(range[0]);
        row.setScoreMax(range[1]);

        try {
            BigDecimal score;
            String reason;
            if ("code".equals(evaluator.getType())) {
                String code = str(config.get("code"));
                CodeEvaluatorRunner.Outcome outcome = codeRunner.run(
                        code, item.getInput(), item.getExpectedOutput(), actualOutput);
                score = outcome.score();
                reason = outcome.reason();
                // 代码评估越界视为脚本写错，直接失败：静默裁剪会让人以为脚本是对的
                if (score.compareTo(range[0]) < 0 || score.compareTo(range[1]) > 0) {
                    throw new CodeEvaluatorRunner.CodeEvalException(
                            "返回值 " + score.toPlainString() + " 不在分数区间 ["
                                    + range[0].toPlainString() + ", " + range[1].toPlainString() + "] 内");
                }
            } else {
                ModelEvaluatorRunner.Result result =
                        modelRunner.evaluate(config, item.getInput(), item.getExpectedOutput(), actualOutput);
                score = result.score();
                reason = result.reason();
            }
            row.setScore(score);
            row.setReason(ParseSupport.truncate(reason, 1000));
            row.setStatus(ITEM_SCORED);
        } catch (Exception ex) {
            row.setStatus(ITEM_FAILED);
            row.setErrorMessage(ParseSupport.truncate(ex.getMessage(), 500));
        }
        return row;
    }

    /**
     * 用发起实验的用户身份调一次智能体，把流聚合成完整回答。
     *
     * <p>走 {@code AgentRunService} 的内部通道：不绑定 API Key、不消耗 Key 配额，
     * 但走的是与真实调用同一套上游链路，测出来的结果才有代表性。
     *
     * <p>必须带超时 {@code block(Duration)}：上游静默断连时 Flux 可能一直不结束，
     * 线程会被长期占住，池只有 10 个线程，几条就能把整个评测堵死。
     */
    private Answer callAgent(Long userId, Long agentId, Long publishedVersionId, String input) {
        RunRequestDTO request = new RunRequestDTO(
                List.of(new com.minicoze.server.openapi.dto.MessageDTO("user", input)),
                false, null, null);

        if (publishedVersionId == null) {
            throw new IllegalStateException("评测实验缺少固定发布版本");
        }
        List<AgentSseFrame> frames = agentRunService
                .stream(userId, String.valueOf(agentId), request, publishedVersionId)
                .collectList()
                .block(Duration.ofSeconds(itemTimeoutSeconds));

        if (frames == null || frames.isEmpty()) {
            throw new IllegalStateException("上游未返回任何数据");
        }

        StringBuilder content = new StringBuilder();
        Integer totalTokens = null;
        Boolean sawDone = false;
        String errorMessage = null;
        String traceId = null;

        for (AgentSseFrame frame : frames) {
            JsonNode node;
            try {
                node = objectMapper.readTree(frame.json());
            } catch (Exception ex) {
                // 单帧坏掉不拖垮整条，与 /run 聚合的处理一致
                continue;
            }
            switch (frame.event()) {
                case "token" -> content.append(node.path("delta").asText(""));
                case "start" -> traceId = node.path("traceId").asText(null);
                case "done" -> {
                    // asInt() 返回基本类型，不能再判 null；0 视为「上游没报 token」而非真的 0
                    int value = node.path("totalTokens").asInt(0);
                    totalTokens = value == 0 ? null : value;
                    sawDone = true;
                }
                case "error" -> errorMessage = node.path("message").asText("上游执行失败");
                default -> {
                    // start / tool_call / tool_result / reference 与打分无关
                }
            }
        }

        if (errorMessage != null) {
            throw new IllegalStateException(errorMessage);
        }
        // 没收到 done 就算失败：静默断连时 content 可能是半截，
        // 拿半截回答去打分只会得到误导性的低分
        if (!sawDone) {
            throw new IllegalStateException("上游未返回 done 帧（可能超时或断流）");
        }
        if (content.length() == 0) {
            throw new IllegalStateException("智能体返回内容为空");
        }
        return new Answer(content.toString(), totalTokens, traceId);
    }

    private List<EvalDatasetItem> loadItems(EvalExperiment experiment) {
        var wrapper = new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<EvalDatasetItem>()
                .eq(EvalDatasetItem::getDatasetId, experiment.getDatasetId())
                .isNull(EvalDatasetItem::getDeletedAt);
        if (experiment.getCaseId() != null) wrapper.eq(EvalDatasetItem::getId, experiment.getCaseId());
        return datasetItemMapper.selectList(wrapper.orderByAsc(EvalDatasetItem::getId));
    }

    /**
     * 按发起时记下的 ID 列表取评估器。
     *
     * <p>已被删除的直接跳过（不报错）：发起时校验过存在性，
     * 执行期间被删属于正常竞争，跳过比整场失败合理。
     */
    private List<EvalEvaluator> loadEvaluators(String evaluatorIds) {
        if (evaluatorIds == null || evaluatorIds.isBlank()) {
            return List.of();
        }
        List<Long> ids = Arrays.stream(evaluatorIds.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(s -> {
                    try {
                        return Long.parseLong(s);
                    } catch (NumberFormatException ex) {
                        return null;
                    }
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
        if (ids.isEmpty()) {
            return List.of();
        }
        return evaluatorMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<EvalEvaluator>()
                        .in(EvalEvaluator::getId, ids)
                        .isNull(EvalEvaluator::getDeletedAt));
    }

    /**
     * 汇总平均分：把每条评估结果的原始分按各自区间归一化到 0–1 再平均。
     *
     * <p>不做归一化直接平均是错的：一个 0–100 的评估器和一个 0–1 的评估器
     * 混在一起，前者会完全压掉后者。
     *
     * <p>分母只算**成功的**评估结果：失败的是「没测出来」，不是「0 分」。
     */
    private BigDecimal averageOf(List<EvalExperimentScore> rows) {
        double sum = 0;
        int count = 0;
        for (EvalExperimentScore row : rows) {
            if (!ITEM_SCORED.equals(row.getStatus()) || row.getScore() == null) {
                continue;
            }
            BigDecimal min = row.getScoreMin() == null ? BigDecimal.ZERO : row.getScoreMin();
            BigDecimal max = row.getScoreMax() == null ? BigDecimal.ONE : row.getScoreMax();
            BigDecimal span = max.subtract(min);
            if (span.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            sum += row.getScore().subtract(min).divide(span, 6, RoundingMode.HALF_UP).doubleValue();
            count++;
        }
        if (count == 0) {
            return null;
        }
        return BigDecimal.valueOf(sum / count).setScale(4, RoundingMode.HALF_UP);
    }

    private String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /** 一次智能体调用的结果 */
    private record Answer(String content, Integer totalTokens, String traceId) {
    }
}


