package com.minicoze.server.openapi.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.openapi.entity.ApiCallLog;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 调用流水 Mapper。被启动类 {@code @MapperScan("com.minicoze.server.**.mapper")} 覆盖，
 * 不需要额外加 {@code @Mapper}。
 */
public interface ApiCallLogMapper extends BaseMapper<ApiCallLog> {
    /**
     * 日配额计数：某把 Key 从零点起已用了几单。
     *
     *  {@code (error_code IS NULL OR error_code <> '42900')} 不能简化成
     * {@code error_code <> '42900'}：PG 里 {@code NULL <> '42900'} 的结果是
     * NULL 不是 TRUE，WHERE 判为假 → 所有正常调用（error_code 恰好是 NULL）
     * 全被过滤掉 → count 恒为 0 → 限流永远不生效。
     *
     *  占位行也算一单：它是真实调用，只是还没落定。
     */
    @Select("""
            SELECT COUNT(*)
            FROM api_call_log
            WHERE api_key_id = #{apiKeyId}
              AND created_at >= #{since}
              AND (error_code IS NULL OR error_code <> #{excludeCode})
            """)
    long countQuotaUsed(@Param("apiKeyId") Long apiKeyId,
                        @Param("since") LocalDateTime since,
                        @Param("excludeCode") String excludeCode);

    /**
     * 用量统计：某把 Key 在时间范围内的按天聚合。
     *
     * <p>{@code success} 用响应状态码落在 2xx 判定（而非 error_code 判空）：
     * 流式占位行落定前 response_status 可能是 null，落到「失败」会夸大失败数。
     *
     * @return 每行 key：{@code day, calls, totalTokens, successCalls, failedCalls, avgDurationMs}
     */
    @Select("""
            SELECT to_char(created_at, 'YYYY-MM-DD') AS day,
                   COUNT(*)                                   AS calls,
                   COALESCE(SUM(total_tokens), 0)             AS total_tokens,
                   COUNT(*) FILTER (WHERE response_status BETWEEN 200 AND 299) AS success_calls,
                   COUNT(*) FILTER (WHERE response_status IS NULL OR response_status >= 400) AS failed_calls,
                   COALESCE(ROUND(AVG(duration_ms)), 0)       AS avg_duration_ms
            FROM api_call_log
            WHERE api_key_id = #{apiKeyId}
              AND created_at >= #{from}
              AND created_at < #{to}
            GROUP BY 1
            ORDER BY 1
            """)
    List<Map<String, Object>> aggregateDailyUsage(@Param("apiKeyId") Long apiKeyId,
                                                  @Param("from") LocalDateTime from,
                                                  @Param("to") LocalDateTime to);

}
