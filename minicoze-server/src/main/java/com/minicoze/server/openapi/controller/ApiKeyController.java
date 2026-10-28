package com.minicoze.server.openapi.controller;


import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.Result;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.openapi.dto.CreateApiKeyRequestDTO;
import com.minicoze.server.openapi.dto.PageRequestDTO;
import com.minicoze.server.openapi.dto.RotateRequestDTO;
import com.minicoze.server.openapi.dto.UpdateApiKeyRequestDTO;
import com.minicoze.server.openapi.service.ApiKeyService;
import com.minicoze.server.openapi.vo.ApiKeyVO;
import com.minicoze.server.openapi.vo.PageResponseVO;
import com.minicoze.server.openapi.vo.RotateResponseVO;
import com.minicoze.server.security.CurrentUserHolder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;


/**
 * API Key 管理接口（JWT 域，Cookie 鉴权），见接口文档 §3.1 ~ §3.6。
 *
 * <p>🔴 userId 一律从 {@code CurrentUserHolder.requireUserId()} 取，
 * <b>不信任请求体里的任何用户标识</b>（接口文档 §3 开头明文规定）。
 *
 * <p>{@code {id}} 用 String 接再转 Long：
 * 直接写 {@code @PathVariable Long id} 时，前端传非法值（如 abc）会抛
 * {@code TypeMismatchException} 被兜底成 50000，而正确错误码应是 40000。
 *
 * <p>🔴 <b>类上的路径不要再写 {@code /api}</b>：{@code context-path} 已经是 {@code /api}
 * （见 application.yml），真实路径 = {@code /api} + 本类的 {@code /v1/api-keys/**}。
 * 写成 {@code /api/v1/api-keys} 会变成 {@code /api/api/v1/api-keys}，多一层。
 */

@Tag(name = "api key", description = "api key的创建、列表、详情、改名、撤销、轮换")
@RestController
@RequestMapping("/v1/api-keys")
public class ApiKeyController {

    private final ApiKeyService apiKeyService;

    public ApiKeyController(ApiKeyService apiKeyService) {
        this.apiKeyService = apiKeyService;
    }

    /**
     * key列表（脱敏）
     */
    @Operation(summary = "key列表", description = "分页返回当前用户的key，永不返回明文")
    @GetMapping
    public Result<PageResponseVO<ApiKeyVO>> list(@Valid PageRequestDTO pageReq) {
        Long userId = CurrentUserHolder.requireUserId();
        return Result.success(apiKeyService.list(userId, pageReq));
    }

    /**
     * //创建key
     */
    @Operation(summary = "创建key", description = "明文仅在本次响应返回，此后不可恢复")
    @PostMapping
    public Result<ApiKeyVO> create(
            @Valid @RequestBody CreateApiKeyRequestDTO dto,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotency

    ) {
        Long userId = CurrentUserHolder.requireUserId();
        return Result.success(apiKeyService.create(userId, dto, idempotency));
    }

    /**
     * key详情（脱敏）
     */
    @Operation(summary = "Key 详情", description = "脱敏详情，已撤销的 Key 也不返回明文")
    @GetMapping("/{id}")
    public Result<ApiKeyVO> detail(@PathVariable String id) {
        Long userId = CurrentUserHolder.requireUserId();
        return Result.success(apiKeyService.detail(userId, parseId(id)));
    }

    /**
     * §3.4 改名 / 改配额（PATCH，字段可部分传）
     */
    @Operation(summary = "改名 / 改配额", description = "只更新传入的字段，不传的保持不变")
    @PatchMapping("/{id}")
    public Result<ApiKeyVO> update(@PathVariable String id,
                                   @Valid @RequestBody UpdateApiKeyRequestDTO dto) {
        Long userId = CurrentUserHolder.requireUserId();
        return Result.success(apiKeyService.update(userId, parseId(id), dto));
    }

    /**
     * §3.5 撤销（终态不可逆，不删数据）
     */
    @Operation(summary = "撤销 Key", description = "标记 revoked 并写撤销时间，不可逆。重复撤销按成功处理")
    @DeleteMapping("/{id}")
    public Result<Void> revoke(@PathVariable String id) {
        Long userId = CurrentUserHolder.requireUserId();
        apiKeyService.revoke(userId, parseId(id));
        return Result.success(null);
    }

    /**
     * §3.6 轮换（旧值立即失效，无宽限期）
     */
    @Operation(summary = "轮换 Key", description = "生成新明文，旧 Key 立即失效。已撤销的 Key 不允许轮换")
    @PostMapping("/{id}/rotate")
    public Result<RotateResponseVO> rotate(@PathVariable String id,
                                           @RequestBody(required = false) RotateRequestDTO dto) {
        Long userId = CurrentUserHolder.requireUserId();
        String reason = dto == null ? null : dto.reason();
        return Result.success(apiKeyService.rotate(userId, parseId(id), reason));
    }

    /**
     * 路径参数转 Long，非法值统一报 40000 而不是被兜底成 50000
     */
    private Long parseId(String id) {
        try {
            return Long.valueOf(id);
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "API Key ID 格式不正确");
        }
    }
}
