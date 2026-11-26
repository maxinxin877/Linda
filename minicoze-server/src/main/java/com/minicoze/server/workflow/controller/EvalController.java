package com.minicoze.server.workflow.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.workflow.dto.CreateEvalCaseRequestDTO;
import com.minicoze.server.workflow.dto.CreateEvalDatasetRequestDTO;
import com.minicoze.server.workflow.dto.CreatePluginEvalDatasetRequestDTO;
import com.minicoze.server.workflow.dto.ImportEvalCasesRequestDTO;
import com.minicoze.server.workflow.dto.StartEvalRunRequestDTO;
import com.minicoze.server.workflow.service.EvalService;
import com.minicoze.server.workflow.vo.EvalCaseResultVO;
import com.minicoze.server.workflow.vo.EvalCaseVO;
import com.minicoze.server.workflow.vo.EvalCompareVO;
import com.minicoze.server.workflow.vo.EvalDatasetVO;
import com.minicoze.server.workflow.vo.EvalRunVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 工作流评测接口。
 *
 * 全部挂在 /eval 下而不是塞进 /workflows：评测是「围绕工作流的回归工具」，
 * 路径上独立一段，前端做菜单和权限时好切，也避免 /workflows/{id}/** 越堆越长。
 */
@Tag(name = "工作流评测", description = "用例管理、批量执行与评分报告")
@RestController
@RequestMapping("/eval")
public class EvalController {

    private final EvalService evalService;

    public EvalController(EvalService evalService) {
        this.evalService = evalService;
    }

    @Operation(summary = "新建评测数据集")
    @PostMapping("/datasets")
    public Result<EvalDatasetVO> createDataset(@RequestBody CreateEvalDatasetRequestDTO request) {
        return Result.success(evalService.createDataset(request));
    }

    @Operation(summary = "数据集列表", description = "可按 workflowId 过滤；返回每个集合的用例数")
    @GetMapping("/datasets")
    public Result<Map<String, Object>> listDatasets(@RequestParam(required = false) String workflowId) {
        List<EvalDatasetVO> list = evalService.listDatasets(workflowId);
        Map<String, Object> data = new HashMap<>();
        data.put("total", list.size());
        data.put("list", list);
        return Result.success(data);
    }

    @Operation(summary = "删除数据集", description = "软删除，历史批次仍可追溯")
    @DeleteMapping("/datasets/{datasetId}")
    public Result<Void> deleteDataset(@PathVariable String datasetId) {
        evalService.deleteDataset(datasetId);
        return Result.success(null);
    }

    @Operation(summary = "新建用例")
    @PostMapping("/datasets/{datasetId}/cases")
    public Result<EvalCaseVO> createCase(@PathVariable String datasetId,
                                         @RequestBody CreateEvalCaseRequestDTO request) {
        return Result.success(evalService.createCase(datasetId, request));
    }

    @Operation(summary = "批量导入用例", description = "整批校验，任一条不合法则一条都不写入")
    @PostMapping("/datasets/{datasetId}/cases/import")
    public Result<Map<String, Object>> importCases(@PathVariable String datasetId,
                                                   @RequestBody ImportEvalCasesRequestDTO request) {
        int inserted = evalService.importCases(datasetId, request);
        Map<String, Object> data = new HashMap<>();
        data.put("inserted", inserted);
        return Result.success(data);
    }

    @Operation(summary = "用例列表")
    @GetMapping("/datasets/{datasetId}/cases")
    public Result<Map<String, Object>> listCases(@PathVariable String datasetId) {
        List<EvalCaseVO> list = evalService.listCases(datasetId);
        Map<String, Object> data = new HashMap<>();
        data.put("total", list.size());
        data.put("list", list);
        return Result.success(data);
    }

    @Operation(summary = "删除用例")
    @DeleteMapping("/datasets/{datasetId}/cases/{caseId}")
    public Result<Void> deleteCase(@PathVariable String datasetId, @PathVariable String caseId) {
        evalService.deleteCase(datasetId, caseId);
        return Result.success(null);
    }

    @Operation(summary = "启动批量评测",
            description = "立即返回 running 批次，前端轮询 /eval/runs/{evalRunId} 看进度；maxFailures 用于失败即停")
    @PostMapping("/datasets/{datasetId}/runs")
    public Result<EvalRunVO> startRun(@PathVariable String datasetId,
                                      @RequestBody(required = false) StartEvalRunRequestDTO request) {
        Integer maxFailures = request == null ? null : request.maxFailures();
        return Result.success(evalService.startRun(datasetId, maxFailures));
    }

    @Operation(summary = "对比两批次的用例差异",
            description = "同一评测集内互比；逐条给 regressed/fixed/unchanged/onlyInBase/onlyInTarget 与总量差值")
    @GetMapping("/runs/compare")
    public Result<EvalCompareVO> compareRuns(@RequestParam String baseRunId,
                                             @RequestParam String targetRunId) {
        return Result.success(evalService.compareRuns(baseRunId, targetRunId));
    }

    @Operation(summary = "查询批次进度")
    @GetMapping("/runs/{evalRunId}")
    public Result<EvalRunVO> getRun(@PathVariable String evalRunId) {
        return Result.success(evalService.getRun(evalRunId));
    }

    @Operation(summary = "新建插件评测数据集", description = "目标是某个插件的某个工具，用例入参即工具参数")
    @PostMapping("/plugin/datasets")
    public Result<EvalDatasetVO> createPluginDataset(@RequestBody CreatePluginEvalDatasetRequestDTO request) {
        return Result.success(evalService.createPluginDataset(request));
    }

    @Operation(summary = "插件评测数据集列表", description = "可按 pluginId 过滤")
    @GetMapping("/plugin/datasets")
    public Result<Map<String, Object>> listPluginDatasets(@RequestParam(required = false) String pluginId) {
        List<EvalDatasetVO> list = evalService.listPluginDatasets(pluginId);
        Map<String, Object> data = new HashMap<>();
        data.put("total", list.size());
        data.put("list", list);
        return Result.success(data);
    }

    @Operation(summary = "启动插件评测批次",
            description = "跑的是真实工具调用（会写 plugin_invocation 流水）；用例接口与工作流评测共用")
    @PostMapping("/plugin/datasets/{datasetId}/runs")
    public Result<EvalRunVO> startPluginRun(@PathVariable String datasetId,
                                            @RequestBody(required = false) StartEvalRunRequestDTO request) {
        Integer maxFailures = request == null ? null : request.maxFailures();
        return Result.success(evalService.startPluginRun(datasetId, maxFailures));
    }

    @Operation(summary = "批次逐条结果", description = "含每条断言的通过情况与 workflowRunId，可点进运行详情")
    @GetMapping("/runs/{evalRunId}/results")
    public Result<Map<String, Object>> listResults(@PathVariable String evalRunId) {
        List<EvalCaseResultVO> list = evalService.listResults(evalRunId);
        Map<String, Object> data = new HashMap<>();
        data.put("total", list.size());
        data.put("list", list);
        return Result.success(data);
    }
}
