package com.minicoze.server.openapi.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;


import java.util.List;

/**
 * 用量统计返回体，对应 {@code GET /v1/usage}。
 *
 * <p>{@code summary} 是所选时间范围内的汇总，{@code daily} 是按天明细。
 *
 * <p><b>为什么每个数值字段都挂 {@link PlainLongSerializer}</b>：
 * 项目在 {@code config/JacksonConfig} 里把 {@code Long} 与 {@code long}
 * 全局序列化成了字符串（为了避免 19 位雪花 ID 在前端丢精度）。
 * 那是 ID 的需要，但计数类字段变字符串会害了调用方 ——
 * {@code "totalCalls": "0"} 做数值比较时是字符串比较，
 * 前端 {@code totalCalls > 100} 会得到错误结果。这里逐个覆盖回数字。
 *
 * <p>{@code apiKeyId} 保持字符串：它就是雪花 ID，本来就该按字符串传。
 */
public record UsageVO(
        String apiKeyId,
        String from,
        String to,
        Summary summary,
        List<Daily> daily
) {
    public record Summary(
            @JsonSerialize(using = PlainLongSerializer.class) long totalCalls,
            @JsonSerialize(using = PlainLongSerializer.class) long totalTokens,
            @JsonSerialize(using = PlainLongSerializer.class) long successCalls,
            @JsonSerialize(using = PlainLongSerializer.class) long failedCalls,
            @JsonSerialize(using = PlainLongSerializer.class) long avgDurationMs
    ) {
    }

    public record Daily(
            String date,
            @JsonSerialize(using = PlainLongSerializer.class) long calls,
            @JsonSerialize(using = PlainLongSerializer.class) long totalTokens,
            @JsonSerialize(using = PlainLongSerializer.class) long successCalls,
            @JsonSerialize(using = PlainLongSerializer.class) long failedCalls,
            @JsonSerialize(using = PlainLongSerializer.class) long avgDurationMs
    ) {
    }
}
