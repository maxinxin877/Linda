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
import com.minicoze.server.modelmanagement.dto.ApiKeyResetDTO;
import com.minicoze.server.modelmanagement.dto.ModelConfigCreateDTO;
import com.minicoze.server.modelmanagement.dto.ModelConfigUpdateDTO;
import com.minicoze.server.modelmanagement.dto.ModelStatusUpdateDTO;
import com.minicoze.server.modelmanagement.service.ModelConfigService;
import com.minicoze.server.modelmanagement.service.ModelProbeService;
import com.minicoze.server.modelmanagement.vo.ApiKeyResetVO;
import com.minicoze.server.modelmanagement.vo.ModelConfigPageVO;
import com.minicoze.server.modelmanagement.vo.ModelConfigVO;
import com.minicoze.server.modelmanagement.vo.ModelProbeResultVO;
import com.minicoze.server.modelmanagement.vo.ModelStatusVO;
import com.minicoze.server.security.CurrentUserHolder;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * 模型配置接口。
 *
 * <p>🔴 <b>所有出参统一 {@code Result<XxxVO>}</b>，绝不返回 Entity：
 * Entity 带 {@code apiKeyCipher} 等密钥列，一旦进入序列化链路就等于泄露。
 */
@Tag(name = "模型管理-模型配置", description = "模型配置 CRUD、启停、API Key 重置")
@RestController
@RequestMapping("/models")
public class ModelConfigController {

    private final ModelConfigService modelConfigService;
    private final ModelProbeService modelProbeService;

    public ModelConfigController(ModelConfigService modelConfigService,
                                 ModelProbeService modelProbeService) {
        this.modelConfigService = modelConfigService;
        this.modelProbeService = modelProbeService;
    }

    @Operation(summary = "新增模型配置",
            description = "服务商不存在/停用 40400；重名 44006；API Key 加密失败 50001")
    @PostMapping
    public Result<ModelConfigVO> create(@RequestBody @Valid ModelConfigCreateDTO request) {
        return Result.success(modelConfigService.create(request, CurrentUserHolder.requireUserId()));
    }

    @Operation(summary = "查询模型配置列表",
            description = "只返回本人创建的 + 系统内置；核心 A 选模型时须传 onlyAvailable=true；页大小上限 100")
    @GetMapping
    public Result<ModelConfigPageVO> list(
            @Parameter(description = "模型名称 / 模型标识模糊搜索")
            @RequestParam(required = false) String keyword,
            @Parameter(description = "按服务商编码过滤")
            @RequestParam(required = false) String providerCode,
            @Parameter(description = "active / disabled")
            @RequestParam(required = false) String status,
            @Parameter(description = "true 时只返回 active 模型")
            @RequestParam(required = false, defaultValue = "false") boolean onlyAvailable,
            @Parameter(description = "chat / embedding / vision / video / rerank")
            @RequestParam(required = false) String modelType,
            @Parameter(description = "页码，默认 1")
            @RequestParam(required = false) Integer page,
            @Parameter(description = "每页条数，默认 20，最大 100")
            @RequestParam(required = false) Integer pageSize) {
        return Result.success(modelConfigService.list(
                keyword, providerCode, status, onlyAvailable, modelType, page, pageSize,
                CurrentUserHolder.requireUserId()));
    }

    @Operation(summary = "查询模型配置详情", description = "不存在或已软删 40401")
    @GetMapping("/{id}")
    public Result<ModelConfigVO> detail(@PathVariable Long id) {
        return Result.success(modelConfigService.detail(id, CurrentUserHolder.requireUserId()));
    }

    @Operation(summary = "更新模型配置",
            description = "字段均可选；apiKey 不传或空串表示保持原 Key；不支持改 providerCode / modelType / embeddingDim（只能删除后重建）")
    @PutMapping("/{id}")
    public Result<ModelConfigVO> update(@PathVariable Long id,
                                        @RequestBody @Valid ModelConfigUpdateDTO request) {
        return Result.success(modelConfigService.update(id, request, CurrentUserHolder.requireUserId()));
    }

    @Operation(summary = "删除模型配置（软删除）",
            description = "软删后名称立即可复用（V2.9.3 部分唯一索引）；同名的存活模型仍唯一；被 Agent 引用 44009")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        modelConfigService.delete(id, CurrentUserHolder.requireUserId());
        return Result.success(null);
    }

    @Operation(summary = "启用 / 停用模型", description = "停用后不参与运行时调用（核心 A / E 须过滤）")
    @PutMapping("/{id}/status")
    public Result<ModelStatusVO> updateStatus(@PathVariable Long id,
                                              @RequestBody @Valid ModelStatusUpdateDTO request) {
        return Result.success(modelConfigService.updateStatus(id, request, CurrentUserHolder.requireUserId()));
    }

    @Operation(summary = "重置 API Key",
            description = "覆盖密文四列并刷新 apiKeyUpdatedAt；不保留旧密文，旧 Key 需自行到上游吊销")
    @PutMapping("/{id}/api-key")
    public Result<ApiKeyResetVO> resetApiKey(@PathVariable Long id,
                                             @RequestBody @Valid ApiKeyResetDTO request) {
        return Result.success(modelConfigService.resetApiKey(id, request, CurrentUserHolder.requireUserId()));
    }

    @Operation(summary = "测试模型连通性",
            description = "解密 Key 后向上游发一次最小请求；失败也是 code=0，看 data.ok / data.reason。"
                    + "模型管理页与单 Agent 编辑页共用本接口")
    @PostMapping("/{id}/test")
    public Result<ModelProbeResultVO> test(@PathVariable Long id) {
        return Result.success(modelProbeService.probe(id, CurrentUserHolder.requireUserId()));
    }
}
