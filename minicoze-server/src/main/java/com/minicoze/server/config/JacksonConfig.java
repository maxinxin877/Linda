package com.minicoze.server.config;

import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

 /**
 * Jackson 全局配置：把 {@link Long} / long 序列化为字符串。
 *
 * 🔴 为什么必须做：JS 的 Number 是 IEEE754双精度，只能精确表示 2^53。
 * 雪花 ID 是 64 位（如 179e32a8d9d25b268483d2b6c3a8e6ef81），
 * 直接序列化会让 JS 解析成 1.79e+17 —— 精度丢失，前端拿到的 ID 打不中后端数据。
 * 典型症状：列表页第一页正常，翻页后全查不到数据。
 *
 * 为什么全局注册而不是逐字段 @JsonSerialize：出参点有几十个，
 * 漏一处就是一个隐蔽的线上 bug，而且不好排查（只在特定 ID 区间复现）。
 * 全局注册保证「所有 Long 都是字符串」，前端只需统一按字符串处理。
 *
 * ⚠️ 对前端的影响：所有 id 类字段都是字符串，前端不要用
 * === 比较数字，需要比较时先转字符串。
 */
@Configuration
public class JacksonConfig {

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer longToStringCustomizer() {
        return builder -> builder
                .serializerByType(Long.class, ToStringSerializer.instance)
                .serializerByType(Long.TYPE, ToStringSerializer.instance);
    }
}
