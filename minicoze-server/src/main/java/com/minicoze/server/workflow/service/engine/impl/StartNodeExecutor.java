package com.minicoze.server.workflow.service.engine.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.service.engine.NodeExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 开始节点：校验入参，并把入参原样交给下游。
 *
 * <p>一期的 StartNodeExecutor 只做 {@code return inputData}，面板里配的
 * {@code inputs[].required/type} 全不生效 —— 用户以为必填被拦住了，实际要一路跑到
 * LLM 节点才发现「变量是空的」。这里在第一个节点就把问题拦住。
 *
 * <p><b>类型校验刻意宽松</b>：经 Agent 调用时，模型经常把数字/布尔传成字符串
 * （{@code "3"} / {@code "true"}）。严格按 JSON 类型拒绝会把正常的工具调用打断，
 * 反而制造「模型反复重试、吃掉工具轮次」的问题（见 docs/42）。因此：
 * <ul>
 *   <li>{@code required} 严格：缺了就报错，这是用户能立刻理解并修复的错误；</li>
 *   <li>类型只拦「明显不对」：数字/布尔接受同义字符串，标量字段收到对象或数组才报错；</li>
 *   <li>未知类型（如 file）不校验，避免把没实现的类型变成阻塞。</li>
 * </ul>
 *
 * <p>校验通过后<b>返回原始 inputData</b>，不做类型转换：转换会改变下游拿到的形状，
 * 与「校验」这件事混在一起，出问题很难分清是校验还是转换。
 */
@Component
public class StartNodeExecutor implements NodeExecutor {

    private static final Logger log = LoggerFactory.getLogger(StartNodeExecutor.class);

    private final ObjectMapper objectMapper;

    public StartNodeExecutor(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
        JsonNode data = node.getData();
        JsonNode inputs = (data == null) ? null : data.get("inputs");

        // 没配 inputs 的老画布：不校验，保持透传
        if (inputs == null || !inputs.isArray() || inputs.isEmpty()) {
            return inputData;
        }

        JsonNode params = parseParams(inputData);

        for (JsonNode field : inputs) {
            String name = text(field, "name");
            if (name == null) {
                continue;
            }
            boolean required = field.path("required").asBoolean(false);
            JsonNode value = (params == null) ? null : params.get(name);
            boolean missing = value == null
                    || value.isNull()
                    || (value.isTextual() && value.asText().isBlank());

            if (missing) {
                if (required) {
                    throw new BusinessException(ErrorCode.PARAM_INVALID, "缺少必填入参: " + name);
                }
                continue;
            }

            assertType(name, text(field, "type"), value);
        }

        return inputData;
    }

    private JsonNode parseParams(String inputData) {
        if (inputData == null || inputData.isBlank()) {
            return null;
        }
        try {
            JsonNode parsed = objectMapper.readTree(inputData);
            if (parsed == null || parsed.isNull()) {
                return null;
            }
            if (!parsed.isObject()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "工作流入参必须是 JSON 对象");
            }
            return parsed;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "工作流入参不是合法 JSON");
        }
    }

    /** 类型校验：只拦明显不对的，见类注释里「刻意宽松」那一段 */
    private void assertType(String name, String type, JsonNode value) {
        if (type == null) {
            return;
        }
        if ("number".equals(type)) {
            if (!value.isNumber() && !isNumericText(value)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "入参 [" + name + "] 应为数字，实际是: " + value);
            }
            return;
        }
        if ("boolean".equals(type)) {
            if (!value.isBoolean() && !isBooleanText(value)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "入参 [" + name + "] 应为布尔值，实际是: " + value);
            }
            return;
        }
        if ("string".equals(type)) {
            if (value.isObject() || value.isArray()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "入参 [" + name + "] 应为字符串，实际传入了对象或数组");
            }
        }
        // file 及其它未实现类型：不校验
    }

    private boolean isNumericText(JsonNode value) {
        if (!value.isTextual()) {
            return false;
        }
        String text = value.asText().trim();
        if (text.isEmpty()) {
            return false;
        }
        try {
            Double.parseDouble(text);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private boolean isBooleanText(JsonNode value) {
        if (!value.isTextual()) {
            return false;
        }
        String text = value.asText().trim();
        return "true".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text);
    }

    private static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText();
        return (text == null || text.isBlank()) ? null : text.trim();
    }

    @Override
    public String getType() {
        return "start";
    }
}
