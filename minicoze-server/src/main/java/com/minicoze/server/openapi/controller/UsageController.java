package com.minicoze.server.openapi.controller;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.Result;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.openapi.ApiKeyContext;
import com.minicoze.server.openapi.service.UsageService;
import com.minicoze.server.openapi.vo.UsageVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 用量统计接口（API Key 域，见 {@code ApiPathDomains.API_KEY_USAGE}）。
 *
 * <p>走 {@code Authorization: Bearer sk-xxx} 鉴权，返回的是**当前这把 Key** 自己的用量，
 * 不能查别人的 —— 归属由鉴权上下文决定，调用方无参数可选。
 */
@Tag(name = "usage", description = "API Key 用量统计")
@RestController
@RequestMapping("/v1/usage")
public class UsageController {

    /** 单次查询的最大时间跨度（天），防止一次拉几年把聚合打爆 */
    private static final int MAX_RANGE_DAYS = 90;

    private final UsageService usageService;

    public UsageController(UsageService usageService) {
        this.usageService = usageService;
    }

    @Operation(summary = "查询当前 API Key 的用量（按天聚合）")
    @GetMapping
    public Result<UsageVO> usage(
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {

        Long apiKeyId = ApiKeyContext.currentApiKeyId();
        if (apiKeyId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "缺少 API Key 身份");
        }

        LocalDate toDate = to == null ? LocalDate.now() : to;
        LocalDate fromDate = from == null ? toDate.minusDays(6) : from;

        if (fromDate.isAfter(toDate)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "from 不能晚于 to");
        }
        if (toDate.toEpochDay() - fromDate.toEpochDay() > MAX_RANGE_DAYS) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "查询跨度不能超过 " + MAX_RANGE_DAYS + " 天");
        }

        return Result.success(usageService.usage(apiKeyId, fromDate, toDate));
    }
}
