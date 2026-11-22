package com.minicoze.server.plugin.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.ErrorCode;

import java.util.Iterator;
import java.util.Map;

/**
 * 插件工具入参校验：必填、类型、枚举。
 *
 * <p>为什么要在 Java 侧校验而不是交给 Python 工具自己报错：
 * 工具实现在 Python，参数错误会被包成 HTTP 200 + success:false，
 * Java 只能把它记成一次「执行失败」的流水 —— 从观测上看，
 * 分不清「用户参数传错」和「工具本身挂了」。在发出请求前拦下来，
 * 错误码统一是 40000，流水都不产生，排障时一眼能看出是哪一类问题。
 *
 * <p>为什么只校验 parameters 里声明过的字段、不拒绝多余字段：
 * 调用方可能是 LLM，它经常顺手多塞几个字段（比如 trace、note）。
 * 因为多一个字段就整个调用失败，收益远小于打扰；
 * 声明过的字段严格校验，未声明的放行，是 Coze/Dify 一类平台的通行口径。
 *
 * <p>parameters 的结构沿用 JSON Schema 的常用子集：
 * {@code {"type":"object","properties":{"city":{"type":"string","enum":["杭州"]}},"required":["city"]}}。
 * 只认 type / enum / required 三个关键字，不追求完整 JSON Schema 兼容 ——
 * 完整校验需要引入 validator 依赖，而插件参数的复杂度远没有到那一步。
 */
public final class PluginArgsValidator {

    private PluginArgsValidator() {
    }

    /**
     * 按工具的 parameters 定义校验实际入参。
     *
     * @param parameters 工具定义里的参数 schema，可为 null（表示不校验）
     * @param args       实际入参，可为 null（此时若有必填项则报错）
     */
    public static void validate(JsonNode parameters, JsonNode args) {
        if (parameters == null || parameters.isNull()) return;

        validateRequired(parameters.get("required"), args);

        JsonNode properties = parameters.get("properties");
        if (properties == null || !properties.isObject() || args == null || !args.isObject()) return;

        Iterator<Map.Entry<String, JsonNode>> fields = properties.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            String name = entry.getKey();
            JsonNode rule = entry.getValue();
            JsonNode value = args.get(name);
            // 缺省值不在这里补，也不把「没传」当错误 —— 必填与否由 required 决定，
            // 可选参数没传是正常情况，静默跳过才能让工具用 Python 侧默认值。
            if (value == null || value.isNull()) continue;
            assertType(name, rule, value);
            assertEnum(name, rule, value);
        }
    }

    private static void validateRequired(JsonNode required, JsonNode args) {
        if (required == null || !required.isArray() || required.isEmpty()) return;
        for (JsonNode field : required) {
            String fieldName = field.asText();
            JsonNode value = (args == null) ? null : args.get(fieldName);
            if (value == null || value.isNull() || (value.isTextual() && value.asText().isBlank())) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "缺少必填参数: " + fieldName);
            }
        }
    }

    private static void assertType(String name, JsonNode rule, JsonNode value) {
        JsonNode typeNode = rule == null ? null : rule.get("type");
        if (typeNode == null || typeNode.isNull()) return;
        String expected = typeNode.asText();
        if (expected == null || expected.isBlank()) return;

        boolean matches = switch (expected) {
            case "string" -> value.isTextual();
            case "number" -> value.isNumber();
            // integer 单独判：JSON 里 1.5 是 number 但不是 integer，
            // 混用会让 Python 侧 range/topK 这类整型参数悄悄退化成浮点
            case "integer" -> value.isIntegralNumber();
            case "boolean" -> value.isBoolean();
            case "array" -> value.isArray();
            case "object" -> value.isObject();
            default -> true;
        };
        if (!matches) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "参数 " + name + " 类型不合法：期望 " + expected + "，实际 " + value.getNodeType().name().toLowerCase());
        }
    }

    private static void assertEnum(String name, JsonNode rule, JsonNode value) {
        JsonNode allowed = rule == null ? null : rule.get("enum");
        if (allowed == null || !allowed.isArray() || allowed.isEmpty()) return;
        for (JsonNode candidate : allowed) {
            if (candidate.equals(value)) return;
        }
        throw new BusinessException(ErrorCode.PARAM_INVALID,
                "参数 " + name + " 取值不在允许范围内，可选值: " + allowed);
    }
}
