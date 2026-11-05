package com.minicoze.server.openapi.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.openapi.entity.ApiCallLog;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

/**
 * 调用流水 Mapper。被启动类 {@code @MapperScan("com.minicoze.server.**.mapper")} 覆盖，
 * 不需要额外加 {@code @Mapper}。
 */
public interface ApiCallLogMapper extends BaseMapper<ApiCallLog> {
    /**
     * 日配额计数：某把 Key 从零点起已用了几单。
     *
     * <p>🔴 <b>{@code (error_code IS NULL OR error_code <> '42900')} 不能简化成
     * {@code error_code <> '42900'}</b>：PG 里 {@code NULL <> '42900'} 的结果是
     * <b>NULL 不是 TRUE</b>，WHERE 判为假 → 所有正常调用（error_code 恰好是 NULL）
     * 全被过滤掉 → count 恒为 0 → 限流永远不生效。
     *
     * <p>⚠️ 占位行也算一单：它是真实调用，只是还没落定。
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

}
