package com.minicoze.server.openapi.vo;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;

import java.io.IOException;

/**
 * 把 long 序列化成 JSON 数字，而不是字符串。
 *
 * <p>项目在 {@code config/JacksonConfig} 里把 {@code Long} 与 {@code long}
 * 全局序列化成了字符串 —— 那是为了 19 位雪花 ID 不在前端丢精度。
 * 但计数类字段（调用次数、token 数、耗时）跟着变字符串会害了调用方：
 * {@code "totalCalls": "0"} 在前端做 {@code > 100} 是字符串比较，结果是错的。
 *
 * <p>用它覆盖个别字段：
 * <pre>{@code
 * @JsonSerialize(using = PlainLongSerializer.class) long totalCalls
 * }</pre>
 *
 * <p>刻意不用 Jackson 的 {@code NumberSerializer}：它需要构造参数，
 * 交给 Spring 当 Bean 实例化会失败。
 */
public class PlainLongSerializer extends JsonSerializer<Long> {

    @Override
    public void serialize(Long value, JsonGenerator gen, SerializerProvider serializers)
            throws IOException {
        if (value == null) {
            gen.writeNull();
        } else {
            gen.writeNumber(value.longValue());
        }
    }
}
