package com.minicoze.server.evaluation.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.evaluation.dto.CreateDatasetDTO;
import com.minicoze.server.evaluation.dto.CreateItemsDTO;
import com.minicoze.server.evaluation.dto.UpdateDatasetDTO;
import com.minicoze.server.evaluation.service.EvalDatasetService;
import com.minicoze.server.evaluation.support.ParseSupport;
import com.minicoze.server.evaluation.vo.DatasetDetailVO;
import com.minicoze.server.evaluation.vo.DatasetVO;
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

import java.util.List;

/**
 * 评测集与条目（7 个接口），见 {@code docs/68-测评管理接口文档-给前端.md} §5.1 ~ §5.7。
 *
 * <p>走的 JWT 域（Cookie 登录态）：{@code /v1/eval/**} 不在
 * {@code ApiPathDomains} 的 API Key 域里，所以参数错误返回 HTTP 200 + code 40000，
 * 与 {@code /v1/agents/**} 的 400 口径不同。前端沿用现有 unwrap 逻辑即可。
 *
 * <p>{@code {datasetId}} 用 String 接再转 Long：直接声明成 Long 时，
 * 前端传非法值会抛 TypeMismatchException 被兜底成 50000，正确应为 40000。
 */
@Tag(name = "评测集", description = "评测集与条目的增删改查")
@RestController
@RequestMapping("/v1/eval/datasets")
public class EvalDatasetController {

    private final EvalDatasetService datasetService;

    public EvalDatasetController(EvalDatasetService datasetService) {
        this.datasetService = datasetService;
    }

    @Operation(summary = "创建评测集")
    @PostMapping
    public Result<DatasetVO> create(@Valid @RequestBody CreateDatasetDTO dto) {
        return Result.success(datasetService.create(dto));
    }

    @Operation(summary = "评测集列表", description = "按名称模糊搜索，只返回当前用户的")
    @GetMapping
    public Result<PageResponseVO<DatasetVO>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String keyword) {
        return Result.success(datasetService.list(page, pageSize, keyword));
    }

    @Operation(summary = "评测集详情", description = "含条目；条目超过一页时用 itemPage 翻页")
    @GetMapping("/{datasetId}")
    public Result<DatasetDetailVO> detail(
            @PathVariable String datasetId,
            @RequestParam(defaultValue = "1") int itemPage,
            @RequestParam(defaultValue = "100") int itemPageSize) {
        return Result.success(datasetService.detail(
                ParseSupport.parseId(datasetId, "datasetId"), itemPage, itemPageSize));
    }

    @Operation(summary = "改评测集", description = "PATCH 语义，不传的字段保持原值")
    @PatchMapping("/{datasetId}")
    public Result<Void> update(@PathVariable String datasetId,
                               @Valid @RequestBody UpdateDatasetDTO dto) {
        datasetService.update(ParseSupport.parseId(datasetId, "datasetId"), dto);
        return Result.success(null);
    }

    @Operation(summary = "删除评测集", description = "级联删除条目；已完成的实验不受影响")
    @DeleteMapping("/{datasetId}")
    public Result<Void> delete(@PathVariable String datasetId) {
        datasetService.delete(ParseSupport.parseId(datasetId, "datasetId"));
        return Result.success(null);
    }

    @Operation(summary = "批量新增条目", description = "单次最多 50 条")
    @PostMapping("/{datasetId}/items")
    public Result<List<DatasetDetailVO.ItemVO>> addItems(@PathVariable String datasetId,
                                                         @Valid @RequestBody CreateItemsDTO dto) {
        return Result.success(datasetService.addItems(
                ParseSupport.parseId(datasetId, "datasetId"), dto));
    }

    @Operation(summary = "删除条目")
    @DeleteMapping("/{datasetId}/items/{itemId}")
    public Result<Void> deleteItem(@PathVariable String datasetId, @PathVariable String itemId) {
        datasetService.deleteItem(ParseSupport.parseId(datasetId, "datasetId"),
                ParseSupport.parseId(itemId, "itemId"));
        return Result.success(null);
    }
}
