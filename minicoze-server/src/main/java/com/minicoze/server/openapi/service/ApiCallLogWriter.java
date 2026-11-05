package com.minicoze.server.openapi.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.openapi.entity.ApiCallLog;
import com.minicoze.server.openapi.mapper.ApiCallLogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;


/**
 * 调用流水写入器。
 *
 * <p>⚠️ <b>所有写库都吞异常</b>：日志是旁路，绝不能因为记日志失败反过来把业务调用搞挂。
 *
 * <p>占位行的识别：占位行<b>没有状态列</b>，靠「token 全 NULL + error_code 空」隐式判断。
 */
@Service
public class ApiCallLogWriter {
    private static final Logger log = LoggerFactory.getLogger(ApiCallLogWriter.class);
    //请求体/响应体快照（超4kb截断）
    private static final int SNAPSHOT_MAX = 4096;
    //限流拒绝的错误码，日配额计数要排除它（否则重复计数）
    private static final String RATE_LIMIT_CODE = String.valueOf(ErrorCode.RATE_LIMITED.getCode());
    private final ApiCallLogMapper apiCallLogMapper;
    private final ObjectMapper objectMapper;

    public ApiCallLogWriter(ApiCallLogMapper apiCallLogMapper, ObjectMapper objectMapper) {
        this.apiCallLogMapper = apiCallLogMapper;
        this.objectMapper = objectMapper;
    }

    //=======================占位====================

    /**
     * 开流前落的占位行参数
     */
    public record Begin(String traceId,
                        Long apiKeyId,
                        Long userId,
                        Long agentId,
                        String endpoint,
                        String method,
                        String requestBody,
                        String clientIp,
                        String userAgent) {
    }

    //占位写入，开流之前执行
    public Long begin(Begin cmd) {
        try {
            ApiCallLog row = new ApiCallLog();

            // 本期 requestId 与 traceId 同值；SDK 接入后改为读 X-Request-Id
            row.setRequestId(cmd.traceId);
            row.setTraceId(cmd.traceId);
            row.setApiKeyId(cmd.apiKeyId());
            row.setUserId(cmd.userId());
            row.setAgentId(cmd.agentId());
            row.setEndpoint(cmd.endpoint());
            row.setMethod(cmd.method());
            row.setRequestBody(truncate(cmd.requestBody()));
            row.setClientIp(cmd.clientIp());
            row.setUserAgent(truncate(cmd.userAgent()));
//response/token/duration/error_code未落定，处于占位状态
            apiCallLogMapper.insert(row);
            return row.getId();
        } catch (Exception ex) {
            log.warn("[call-log] insert placeholder failed,endpoint={},msg={}",
                    cmd.endpoint(), ex.getMessage());
            return null;

        }
    }

    //========================落定=====================
    /**
     * @param upstreamTraceId 调核心 E 时用的 traceId（取自上游 start 帧），
     *                        排障时只有它能对上 E 侧日志，与对外 traceId 不是同一个值
     */
    public record Finish(Integer responseStatus,
                         String responseBody,
                         Integer promptTokens,
                         Integer completionTokens,
                         Integer totalTokens,
                         Integer durationMs,
                         String errorCode,
                         String upstreamTraceId) {

    }

    /**
     * 占位行落定。只调用一次，幂等覆盖同样字段，但不是每一帧都调用
     */
    public void finish(Long id, Finish cmd) {
        if (id == null) {
            return;
        }
        try {
            ApiCallLog patch = new ApiCallLog();
            patch.setId(id);
            patch.setResponseStatus(cmd.responseStatus());
            patch.setResponseBody(truncate(cmd.responseBody()));
            patch.setPromptTokens(cmd.promptTokens());
            patch.setCompletionTokens(cmd.completionTokens());
            patch.setTotalTokens(cmd.totalTokens());
            patch.setDurationMs(cmd.durationMs());
            patch.setErrorCode(cmd.errorCode());
            patch.setUpstreamTraceId(cmd.upstreamTraceId());
            apiCallLogMapper.updateById(patch);

        } catch (Exception e) {
            log.warn("[call-log] finish failed,id={},msg={}", id, e.getMessage());
        }
    }

    //=================一次性完整行，限流拦截器专用================

    /**
     * 请求在进入controller之前就被拦截下来，走不到begin/finish这套流程，只能整行插入这套流程
     */
    public void record(ApiCallLog row) {
        try {
            row.setRequestBody(truncate(row.getRequestBody()));
            row.setResponseBody(truncate(row.getResponseBody()));
            row.setUserAgent(truncate(row.getUserAgent()));
            // 🔴 必须真正落库：这是限流拒绝场景的一次性完整行，不走 begin/finish
            apiCallLogMapper.insert(row);

        } catch (Exception e) {
            log.warn("[call-log] record failed,endpoint={},msg={}", row.getEndpoint(), e.getMessage());

        }

    }


    //=============日配额计数===============

    /**
     * 某把 Key 从 {@code since} 起已消耗的单数。
     *
     * @param since 今日零点（调用方算好传进来，便于测试）
     */
    private long countQuotaUsed(Long apiKeyId, LocalDateTime since) {
        try {
            return apiCallLogMapper.countQuotaUsed(apiKeyId, since, RATE_LIMIT_CODE);
        } catch (Exception ex) {

            // 查不到就当 0：宁可放过一次限流，也不能因为查日志失败而拒绝全部请求
            log.warn("[call-log] count quota failed, apiKeyId={}, msg={}", apiKeyId, ex.getMessage());
            return 0L;
        }
    }

    /**
     * 某把 Key 今日（零点起）已消耗的单数，限流拦截器专用。
     *
     * <p>⚠️ 计数已排除 error_code=42900 的行（限流拒绝本身不占配额，否则重复计数），
     * 占位行也算一单（真实调用，只是还没落定）。
     */
    public long countTodayUsed(Long apiKeyId) {
        return countQuotaUsed(apiKeyId, todayStart());
    }

    //通用截断函数，字符串超过4096就截断
    private String truncate(String value) {
        if (value == null) {
            return null;
        }
        return value.length() <= SNAPSHOT_MAX ? value : value.substring(0, SNAPSHOT_MAX);
    }

    //今日零点
    public LocalDateTime todayStart() {
        return LocalDateTime.now().toLocalDate().atStartOfDay();
    }

}
