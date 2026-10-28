package com.minicoze.server.modelmanagement.controller;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.minicoze.server.common.Result;
import com.minicoze.server.modelmanagement.dto.ModelProviderCreateDTO;
import com.minicoze.server.modelmanagement.dto.ModelProviderUpdateDTO;
import com.minicoze.server.modelmanagement.service.ModelProviderService;
import com.minicoze.server.modelmanagement.vo.ModelProviderListVO;
import com.minicoze.server.modelmanagement.vo.ModelProviderVO;
import com.minicoze.server.security.CurrentUserHolder;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * 服务商接口。
 * <p>context-path 已是 {@code /api}，此处只写资源路径，禁止再拼 {@code /api}。
 */
@Tag(name = "模型管理-服务商", description = "服务商查询与自定义服务商维护")
@RestController
@RequestMapping("/model-providers")
public class ModelProviderController {

    private final ModelProviderService modelProviderService;

    public ModelProviderController(ModelProviderService modelProviderService) {
        this.modelProviderService = modelProviderService;
    }

    @Operation(summary = "查询服务商列表",
            description = "返回系统内置 + 本人创建的自定义服务商；默认只返回 active，includeDisabled=true 返回全部；不分页")
    @GetMapping
    public Result<ModelProviderListVO> list(
            @Parameter(description = "active / disabled")
            @RequestParam(required = false) String status,
            @Parameter(description = "true 时返回全部状态，默认 false")
            @RequestParam(required = false) Boolean includeDisabled,
            @Parameter(description = "服务商名称 / 编码模糊搜索")
            @RequestParam(required = false) String keyword) {
        return Result.success(modelProviderService.list(status, includeDisabled, keyword,
                CurrentUserHolder.requireUserId()));
    }

    @Operation(summary = "查询服务商详情")
    @GetMapping("/{id}")
    public Result<ModelProviderVO> detail(@PathVariable Long id) {
        return Result.success(modelProviderService.detail(id, CurrentUserHolder.requireUserId()));
    }

    @Operation(summary = "新增服务商", description = "仅创建自定义 OpenAI 兼容服务商（isBuiltin=false）")
    @PostMapping
    public Result<ModelProviderVO> create(@RequestBody @Valid ModelProviderCreateDTO request) {
        return Result.success(modelProviderService.create(request, CurrentUserHolder.requireUserId()));
    }

    @Operation(summary = "更新服务商",
            description = "字段均可选；内置服务商只读（44008）；任何服务商都不可改 code / protocol（40000）")
    @PutMapping("/{id}")
    public Result<ModelProviderVO> update(@PathVariable Long id,
                                          @RequestBody @Valid ModelProviderUpdateDTO request) {
        return Result.success(modelProviderService.update(id, request, CurrentUserHolder.requireUserId()));
    }

    @Operation(summary = "删除服务商（软删除）",
            description = "内置服务商 44008；该服务商下仍有未删除模型 44009")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        modelProviderService.delete(id, CurrentUserHolder.requireUserId());
        return Result.success(null);
    }
}
