package com.minicoze.server.workflow.service;

import com.minicoze.server.workflow.dto.CreateEvalCaseRequestDTO;
import com.minicoze.server.workflow.dto.CreateEvalDatasetRequestDTO;
import com.minicoze.server.workflow.dto.CreatePluginEvalDatasetRequestDTO;
import com.minicoze.server.workflow.dto.CreateEvalScheduleRequestDTO;
import com.minicoze.server.workflow.dto.ImportEvalCasesRequestDTO;
import com.minicoze.server.workflow.dto.UpdateEvalCaseRequestDTO;
import com.minicoze.server.workflow.vo.EvalCaseResultVO;
import com.minicoze.server.workflow.vo.EvalCaseVO;
import com.minicoze.server.workflow.vo.EvalCompareVO;
import com.minicoze.server.workflow.vo.EvalDatasetVO;
import com.minicoze.server.workflow.vo.EvalRunVO;
import com.minicoze.server.workflow.vo.EvalScheduleVO;
import java.util.List;
import java.util.Map;

/**
 * 工作流评测：用例管理 + 批量执行 + 评分报告。
 *
 * 定位是「回归工具」而不是「模型评测平台」：它回答的是
 * 「我改了画布/提示词之后，原来能过的用例还能过吗、多花了多少 token」，
 * 不做打分模型、不做人工标注、不做 A/B 流量。
 */
public interface EvalService {

    EvalDatasetVO createDataset(CreateEvalDatasetRequestDTO request);

    List<EvalDatasetVO> listDatasets(String workflowId);

    void deleteDataset(String datasetId);

    EvalCaseVO createCase(String datasetId, CreateEvalCaseRequestDTO request);

    List<EvalCaseVO> listCases(String datasetId);

    /**
     * 批量导入，返回成功导入的条数。整批校验失败时不会写入任何一条。
     */
    int importCases(String datasetId, ImportEvalCasesRequestDTO request);

    void deleteCase(String datasetId, String caseId);

    /**
     * 启动批量执行。立即返回 running 状态的批次，前端轮询 {@link #getRun(String)}。
     *
     * @param maxFailures 连续失败多少条后中止，null 或 0 表示跑完全部
     */
    EvalRunVO startRun(String datasetId, Integer maxFailures);

    EvalRunVO getRun(String evalRunId);

    List<EvalCaseResultVO> listResults(String evalRunId);

    /**
     * 对比同一评测集的两批次。
     *
     * 只允许同一数据集内的两次批次互比：跨集的用例集合不同，比出来的差异没有含义。
     *
     * @param baseRunId   基准批次（旧）
     * @param targetRunId 目标批次（新）
     */
    EvalCompareVO compareRuns(String baseRunId, String targetRunId);
    /**
     * 修改用例内容（name/input/expect 整体替换，enabled 可选）。
     *
     * 之所以要有这个方法：删了重建会让 caseId 变，评测对比就认不出「同一条用例」，
     * 回归趋势也就断了。
     */
    EvalCaseVO updateCase(String datasetId, String caseId, UpdateEvalCaseRequestDTO request);

    /**
     * 中止一个正在跑的评测批次。
     *
     * 语义是「当前用例跑完就不再跑后续用例」，不是立刻杀掉线程：
     * 硬杀会让已发出的模型调用白花钱、并留下半条明细记录。
     */
    Map<String, Object> cancelRun(String evalRunId);
    // ==================== 定时评测 ====================

    /** 新建定时配置：只支持固定间隔，下次运行时间 = 现在 + 间隔。 */
    EvalScheduleVO createSchedule(CreateEvalScheduleRequestDTO request);

    /** 某个数据集下的定时配置列表（已软删的不返回）。 */
    List<EvalScheduleVO> listSchedules(String datasetId);

    /** 软删定时配置，同时停用：留着会给调度器制造「已删除但还在跑」的坑。 */
    void deleteSchedule(String scheduleId);

    /** 手动触发一次（不影响下次时间，方便演示与排障）。 */
    EvalRunVO triggerSchedule(String scheduleId);

    /** 调度器入口：跑所有到期的配置，返回本次触发条数。 */
    int runDueSchedules();

    /**
     * 以指定用户身份启动批次。
     *
     * 定时任务线程没有登录态，而批次要记 created_by、工作流归属也要校验，
     * 所以由调用方明确给出身份（数据集所有者为默认值），而不是让底层去猜。
     */
    EvalRunVO startRunAsUser(String datasetId, Integer maxFailures, Long userId);

    /**
     * 创建插件评测数据集：目标是「某个插件的某个工具」。
     *
     * 与工作流数据集共用用例表与批次表，只在这里指定目标类型，
     * 前端拿 datasetId 之后调用的用例接口完全一样。
     */
    EvalDatasetVO createPluginDataset(CreatePluginEvalDatasetRequestDTO request);

    /**
     * 插件评测数据集列表。pluginId 为空时返回当前用户的全部插件评测集。
     */
    List<EvalDatasetVO> listPluginDatasets(String pluginId);

    /**
     * 启动插件用例批次。执行的是真实工具调用（会写 plugin_invocation 流水），
     * 因此这条路径既验证工具返回，也顺带积累调用统计。
     */
    EvalRunVO startPluginRun(String datasetId, Integer maxFailures);
}
