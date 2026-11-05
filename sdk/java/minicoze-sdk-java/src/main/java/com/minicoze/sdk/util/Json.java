package com.minicoze.sdk.util;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 全局共享的 ObjectMapper。
 *
 * <p>⚠️ 必须是单例：ObjectMapper 创建成本高，且线程安全（配置完成后）。
 * 每个请求 new 一个会让 SDK 比不用还慢。
 */
public final class Json {

    public static final ObjectMapper MAPPER = new ObjectMapper()
            // 后端加字段时 SDK 不会炸（向前兼容）
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private Json() {
    }
}
