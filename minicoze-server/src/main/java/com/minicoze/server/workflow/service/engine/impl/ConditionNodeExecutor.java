package com.minicoze.server.workflow.service.engine.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.service.engine.NodeExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 判断节点（IF）：比较结果决定走 true 出口还是 false 出口。
 *
 * <p>它<b>只负责路由，不产出业务数据</b>：输出固定 {@code {"branch":"true"|"false"}}，
 * 引擎据它裁剪下游子图，被裁掉的节点记为 skipped。
 *
 * <p>比较规则（已与前端冻结，改这里必须同步改契约）：
 * <ul>
 *   <li>{@code notEmpty}：left 去首尾空格后非空 → true，不看 right；</li>
 *   <li>{@code equals}：两边各去空格后完全相等（区分大小写）；left 为空一律 false；</li>
 *   <li>{@code contains}：left 包含 right 子串（区分大小写）；</li>
 *   <li>{@code gt} / {@code lt}：两边都能解析成数字才比较，否则 false（不抛错）；</li>
 *   <li>right <b>不解析变量</b>，按字面量处理，避免双重替换带来的歧义。</li>
 * </ul>
 *
 * <p>left 到达这里时引擎已经做完变量替换，所以这里拿到的是"值"而不是模板。
 */
@Component
public class ConditionNodeExecutor implements NodeExecutor {

    private static final Logger log = LoggerFactory.getLogger(ConditionNodeExecutor.class);

    private final ObjectMapper objectMapper;

    public ConditionNodeExecutor(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
        JsonNode data = node.getData();
        String left = text(data, "left");
        String op = text(data, "op");
        String right = text(data, "right");

        if (op == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "判断节点缺少比较方式（op），可选：contains / equals / notEmpty / gt / lt");
        }

        boolean matched = evaluate(left == null ? "" : left, op.toLowerCase(Locale.ROOT), right == null ? "" : right);

        Map<String, String> output = new HashMap<>();
        output.put("branch", matched ? "true" : "false");

        log.info("判断节点执行 nodeId={} op={} matched={} traceId={}", node.getId(), op, matched, traceId);

        try {
            return objectMapper.writeValueAsString(output);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "判断节点输出序列化失败: " + e.getMessage());
        }
    }

    private boolean evaluate(String left, String op, String right) {
        switch (op) {
            case "notempty":
                return !left.trim().isEmpty();
            case "equals":
                // 空值不参与等值判定：两个空字段"相等"在业务上毫无意义，只会掩盖配置错误
                return !left.trim().isEmpty() && left.trim().equals(right.trim());
            case "contains":
                return !left.isEmpty() && left.contains(right);
            case "gt":
            case "lt": {
                Double leftNumber = parseNumber(left);
                Double rightNumber = parseNumber(right);
                if (leftNumber == null || rightNumber == null) {
                    // 不是数字就判 false，而不是抛错：分支判断失败不该让整次运行挂掉
                    return false;
                }
                return "gt".equals(op) ? leftNumber > rightNumber : leftNumber < rightNumber;
            }
            default:
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "不支持的比较方式: " + op + "，可选：contains / equals / notEmpty / gt / lt");
        }
    }

    private static Double parseNumber(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Double.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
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
        return (text == null || text.isBlank()) ? null : text;
    }

    @Override
    public String getType() {
        return "condition";
    }
}
