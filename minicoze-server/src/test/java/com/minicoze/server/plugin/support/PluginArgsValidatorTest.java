package com.minicoze.server.plugin.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 入参校验的回归测试。
 *
 * <p>为什么每条「不报错」的用例都要配一条「必须报错」的对照：
 * 这个类的默认行为是放行（没声明 type、没声明 required 就什么都不查），
 * 只写正向用例的话，把 validate 整个注释掉测试依然全绿 —— 那是假绿。
 */
class PluginArgsValidatorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private JsonNode json(String raw) {
        try {
            return objectMapper.readTree(raw);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static final String WEATHER_SCHEMA = """
            {
              "type": "object",
              "properties": {
                "city": {"type": "string"},
                "days": {"type": "integer"},
                "unit": {"type": "string", "enum": ["c", "f"]}
              },
              "required": ["city"]
            }
            """;

    @Test
    void 必填缺失时报错() {
        BusinessException error = assertThrows(BusinessException.class,
                () -> PluginArgsValidator.validate(json(WEATHER_SCHEMA), json("{\"days\":3}")));
        assertTrue(error.getMessage().contains("缺少必填参数: city"), "实际: " + error.getMessage());
    }

    @Test
    void 必填只传空白也算缺失() {
        assertThrows(BusinessException.class,
                () -> PluginArgsValidator.validate(json(WEATHER_SCHEMA), json("{\"city\":\"   \"}")));
    }

    @Test
    void 类型不符时报错() {
        BusinessException error = assertThrows(BusinessException.class,
                () -> PluginArgsValidator.validate(json(WEATHER_SCHEMA), json("{\"city\":123}")));
        assertTrue(error.getMessage().contains("参数 city 类型不合法"), "实际: " + error.getMessage());
    }

    @Test
    void 整型参数传小数报错() {
        // 1.5 是合法的 number，但不是 integer；必须能拦住
        assertThrows(BusinessException.class,
                () -> PluginArgsValidator.validate(json(WEATHER_SCHEMA), json("{\"city\":\"杭州\",\"days\":1.5}")));
    }

    @Test
    void 整型参数传整数通过() {
        assertDoesNotThrow(() -> PluginArgsValidator.validate(
                json(WEATHER_SCHEMA), json("{\"city\":\"杭州\",\"days\":3}")));
    }

    @Test
    void 枚举外取值报错() {
        BusinessException error = assertThrows(BusinessException.class,
                () -> PluginArgsValidator.validate(json(WEATHER_SCHEMA), json("{\"city\":\"杭州\",\"unit\":\"k\"}")));
        assertTrue(error.getMessage().contains("不在允许范围内"), "实际: " + error.getMessage());
    }

    @Test
    void 枚举内取值通过() {
        assertDoesNotThrow(() -> PluginArgsValidator.validate(
                json(WEATHER_SCHEMA), json("{\"city\":\"杭州\",\"unit\":\"c\"}")));
    }

    @Test
    void 未声明的多余字段放行() {
        // LLM 常常顺手多塞字段，多一个就失败会误伤真实调用
        assertDoesNotThrow(() -> PluginArgsValidator.validate(
                json(WEATHER_SCHEMA), json("{\"city\":\"杭州\",\"trace\":\"abc\",\"note\":123}")));
    }

    @Test
    void 工具没定义参数时一律放行() {
        assertDoesNotThrow(() -> PluginArgsValidator.validate(null, json("{}")));
        assertDoesNotThrow(() -> PluginArgsValidator.validate(json("{}"), json("{\"any\":1}")));
    }

    @Test
    void 可选参数不传不报错() {
        assertDoesNotThrow(() -> PluginArgsValidator.validate(json(WEATHER_SCHEMA), json("{\"city\":\"杭州\"}")));
    }
}
