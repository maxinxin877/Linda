package com.minicoze.server.evaluation.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.evaluation.dto.CreateEvaluatorDTO;
import com.minicoze.server.evaluation.dto.UpdateEvaluatorDTO;
import com.minicoze.server.evaluation.service.EvalEvaluatorService;
import com.minicoze.server.evaluation.support.ParseSupport;
import com.minicoze.server.evaluation.vo.EvaluatorDetailVO;
import com.minicoze.server.evaluation.vo.EvaluatorVO;
import com.minicoze.server.openapi.vo.PageResponseVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 评估器（5 个接口），见 {@code docs/68-测评管理接口文档-给前端.md} §5.8 ~ §5.12。
 *
 * <p>列表**不返回 config**：提示词与打分代码正文很长，列表页用不上，
 * 要编辑走详情接口。
 */
@Tag(name = "评估器", description = "模型评估 / 代码评估两种打分方式")
@RestController
@RequestMapping("/v1/eval/evaluators")
public class EvalEvaluatorController {

    private final EvalEvaluatorService evaluatorService;

    public EvalEvaluatorController(EvalEvaluatorService evaluatorService) {
        this.evaluatorService = evaluatorService;
    }

    @Operation(summary = "创建评估器")
    @PostMapping
    public Result<EvaluatorVO> create(@Valid @RequestBody CreateEvaluatorDTO dto) {
        return Result.success(evaluatorService.create(dto));
    }

    @Operation(summary = "评估器列表", description = "可按 type 与名称过滤；不含 config")
    @GetMapping
    public Result<PageResponseVO<EvaluatorVO>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String keyword) {
        return Result.success(evaluatorService.list(page, pageSize, type, keyword));
    }

    @Operation(summary = "评估器详情", description = "含 config 全文")
    @GetMapping("/{evaluatorId}")
    public Result<EvaluatorDetailVO> detail(@PathVariable String evaluatorId) {
        return Result.success(evaluatorService.detail(
                ParseSupport.parseId(evaluatorId, "evaluatorId")));
    }

    @Operation(summary = "改评估器", description = "PATCH 语义；改 type 时必须同时给 config")
    @PatchMapping("/{evaluatorId}")
    public Result<Void> update(@PathVariable String evaluatorId,
                               @Valid @RequestBody UpdateEvaluatorDTO dto) {
        evaluatorService.update(ParseSupport.parseId(evaluatorId, "evaluatorId"), dto);
        return Result.success(null);
    }

    @Operation(summary = "删除评估器", description = "不影响已完成实验的报告（报告存的是快照）")
    @DeleteMapping("/{evaluatorId}")
    public Result<Void> delete(@PathVariable String evaluatorId) {
        evaluatorService.delete(ParseSupport.parseId(evaluatorId, "evaluatorId"));
        return Result.success(null);
    }
}
