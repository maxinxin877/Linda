package com.minicoze.server.workflow.service;

import com.minicoze.server.workflow.dto.CreateEvalCaseRequestDTO;
import com.minicoze.server.workflow.dto.CreateEvalDatasetRequestDTO;
import com.minicoze.server.workflow.dto.CreatePluginEvalDatasetRequestDTO;
import com.minicoze.server.workflow.dto.ImportEvalCasesRequestDTO;
import com.minicoze.server.workflow.vo.EvalCaseResultVO;
import com.minicoze.server.workflow.vo.EvalCaseVO;
import com.minicoze.server.workflow.vo.EvalCompareVO;
import com.minicoze.server.workflow.vo.EvalDatasetVO;
import com.minicoze.server.workflow.vo.EvalRunVO;
import java.util.List;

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
