package com.minicoze.server.evaluation.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.evaluation.dto.CreateExperimentDTO;
import com.minicoze.server.evaluation.service.EvalExperimentService;
import com.minicoze.server.evaluation.support.ParseSupport;
import com.minicoze.server.evaluation.vo.EvalReportVO;
import com.minicoze.server.evaluation.vo.ExperimentDetailVO;
import com.minicoze.server.evaluation.vo.ExperimentVO;
import com.minicoze.server.openapi.vo.PageResponseVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 实验与报告（4 个接口），见 {@code docs/68-测评管理接口文档-给前端.md} §5.13 ~ §5.16。
 *
 * <p>发起实验是**异步**的：返回 {@code {experimentId, status: "queued"}} 后，
 * 前端轮询详情接口（建议 2 秒一次），status 变成终态就停。
 * 状态机：{@code queued → running → succeeded / failed / partial}。
 */
@Tag(name = "实验与报告", description = "发起实验、看逐条得分、看报告")
@RestController
@RequestMapping("/v1/eval/experiments")
public class EvalExperimentController {

    private final EvalExperimentService experimentService;

    public EvalExperimentController(EvalExperimentService experimentService) {
        this.experimentService = experimentService;
    }

    @Operation(summary = "发起实验", description = "异步执行，立即返回 queued")
    @PostMapping
    public Result<EvalExperimentService.Created> create(
            @Valid @RequestBody CreateExperimentDTO dto) {
        return Result.success(experimentService.create(dto));
    }

    @Operation(summary = "实验列表")
    @GetMapping
    public Result<PageResponseVO<ExperimentVO>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String datasetId,
            @RequestParam(required = false) String agentId) {
        return Result.success(experimentService.list(page, pageSize, datasetId, agentId));
    }

    @Operation(summary = "实验详情", description = "含逐条得分；前端轮询这个接口判断是否结束")
    @GetMapping("/{experimentId}")
    public Result<ExperimentDetailVO> detail(@PathVariable String experimentId) {
        return Result.success(experimentService.detail(
                ParseSupport.parseId(experimentId, "experimentId")));
    }

    @Operation(summary = "实验报告", description = "按问题优先重排：失败条目 + 最差条目")
    @GetMapping("/{experimentId}/report")
    public Result<EvalReportVO> report(@PathVariable String experimentId) {
        return Result.success(experimentService.report(
                ParseSupport.parseId(experimentId, "experimentId")));
    }
}
