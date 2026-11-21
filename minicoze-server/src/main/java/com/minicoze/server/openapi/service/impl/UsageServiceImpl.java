package com.minicoze.server.openapi.service.impl;

import com.minicoze.server.openapi.mapper.ApiCallLogMapper;
import com.minicoze.server.openapi.service.UsageService;
import com.minicoze.server.openapi.vo.UsageVO;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 用量统计实现：把账本 {@code api_call_log} 按天聚合成 {@link UsageVO}。
 *
 * <p>只查当前 API Key 自己的账本 —— 归属由调用方（Controller）从鉴权上下文
 * 传入 apiKeyId，本类不做任何越权判断，也不该被外部绕过。
 */
@Service
public class UsageServiceImpl implements UsageService {

    private final ApiCallLogMapper apiCallLogMapper;

    public UsageServiceImpl(ApiCallLogMapper apiCallLogMapper) {
        this.apiCallLogMapper = apiCallLogMapper;
    }

    @Override
    public UsageVO usage(Long apiKeyId, LocalDate from, LocalDate to) {
        // to 是「含」语义，SQL 用「< to+1 天」的开放式区间，避免漏掉当天 23:59:59 之后到 00:00 之前的记录
        List<Map<String, Object>> rows = apiCallLogMapper.aggregateDailyUsage(
                apiKeyId,
                from.atStartOfDay(),
                to.plusDays(1).atStartOfDay());

        long totalCalls = 0;
        long totalTokens = 0;
        long successCalls = 0;
        long failedCalls = 0;
        long avgDurationSum = 0;
        long daysWithCalls = 0;

        List<UsageVO.Daily> daily = new java.util.ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            long calls = asLong(row.get("calls"));
            long tokens = asLong(row.get("total_tokens"));
            long success = asLong(row.get("success_calls"));
            long failed = asLong(row.get("failed_calls"));
            long avgMs = asLong(row.get("avg_duration_ms"));

            daily.add(new UsageVO.Daily(
                    String.valueOf(row.get("day")),
                    calls, tokens, success, failed, avgMs));

            totalCalls += calls;
            totalTokens += tokens;
            successCalls += success;
            failedCalls += failed;
            if (calls > 0) {
                avgDurationSum += avgMs;
                daysWithCalls++;
            }
        }

        long avgDurationMs = daysWithCalls == 0 ? 0 : avgDurationSum / daysWithCalls;
        return new UsageVO(
                String.valueOf(apiKeyId),
                from.toString(),
                to.toString(),
                new UsageVO.Summary(totalCalls, totalTokens, successCalls, failedCalls, avgDurationMs),
                daily);
    }

    private static long asLong(Object value) {
        if (value == null) {
            return 0;
        }
        return ((Number) value).longValue();
    }
}
