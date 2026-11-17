package com.minicoze.server.openapi.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;

/*
返回给前端的
 */

/*
@JsonInclude(NON_NULL) 会让从未调用过的 Key 不输出 lastUsedAt。
接口文档 §3.1 的示例里这个字段是有值的（"2026-10-15 14:22:10"），所以不算错；
但新创建的 Key 响应里不会有这个字段，前端取值时要按可选字段处理（data.lastUsedAt ?? '未使用'），别当成一定有。
 */

@JsonInclude(JsonInclude.Include.NON_NULL)//序列化输出时值为null直接不输出
public record ApiKeyVO(
        String id,
        String name,
        String secret,
        String keyPrefix,
        String maskedKey,
        Integer qpsLimit,
        Integer dailyLimit,
        String status,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "Asia/Shanghai")
        LocalDateTime lastUsedAt,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "Asia/Shanghai")
        LocalDateTime createdAt,
        /** 撤销时间，未撤销则为 null */
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "Asia/Shanghai")
        LocalDateTime revokedAt,
        /**
         * 绑定的智能体 ID。
         * null = 未限定（scope.agents = ["*"]），这类 Key 只能走带 ID 的地址。
         */
        String agentId
) {
}
