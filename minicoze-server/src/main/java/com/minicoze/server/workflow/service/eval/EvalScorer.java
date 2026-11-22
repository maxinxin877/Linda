package com.minicoze.server.workflow.service.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 评测用例的评分器：把「期望」翻译成一串可判定的断言。
 *
 * 设计取舍：
 * - 一次用例可以配多条断言，全部通过才算通过（AND），并且把每条断言的结果都留下，
 *   否则失败时只知道「没通过」，不知道是内容不对还是超时超 token。
 * - 未识别的断言键判为失败而不是忽略。写错一个键名（maxDuration 而不是 maxDurationMs）
 *   在「忽略未知键」的实现下会静默变绿，这正是评测最不能出现的假绿。
 * - 文本匹配统一在「整条运行结果序列化后的字符串」上做，因为不同工作流的输出结构不同
 *   （可能是 {"answer": "..."}，也可能是 {"items": [...]}），要求用例写死路径会把用例
 *   绑死在某个画布上。
 */
@Component
public class EvalScorer {

    private static final String RULE_STATUS = "statusEquals";
    private static final String RULE_CONTAINS = "contains";
    private static final String RULE_NOT_CONTAINS = "notContains";
    private static final String RULE_REGEX = "regex";
    private static final String RULE_JSON_SCHEMA = "jsonSchema";
    private static final String RULE_MAX_DURATION = "maxDurationMs";
    private static final String RULE_MAX_TOKENS = "maxTokens";
    private static final String RULE_ERROR_CONTAINS = "errorContains";

    private final ObjectMapper objectMapper;

    public EvalScorer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 一条断言的结果。
     *
     * @param rule   断言名，与用例里的键一一对应，便于前端定位是哪条没过
     * @param passed 是否通过
     * @param detail 人话说明，失败时必须能看出「期望什么、实际什么」
     */
    public record Score(String rule, boolean passed, String detail) {
    }

    /**
     * 一条用例的执行结果快照，评分只看这几个字段。
     *
     * @param status     运行状态（success / failed / skipped）
     * @param output     工作流最终输出，可能是 null（运行失败时）
     * @param durationMs 端到端耗时
     * @param tokens     本轮消耗的总 token
     * @param error      失败原因（插件调用被入参校验挡下时会带上来，工作流正常时为 null）
     */
    public record Outcome(String status, JsonNode output, Integer durationMs, Long tokens, String error) {
    }

    /**
     * 一条用例的判定结果。
     *
     * @param passed  全部断言是否都通过
     * @param scores  逐条断言明细
     * @param summary 给列表页用的一句话结论
     */
    public record Verdict(boolean passed, List<Score> scores, String summary) {
    }

    public Verdict evaluate(JsonNode expect, Outcome outcome) {
        List<Score> scores = new ArrayList<>();
        if (expect == null || !expect.isObject() || expect.isEmpty()) {
            // 没有配断言 = 无法判定，不能当成通过：评测的价值全在判定上
            scores.add(new Score("expect", false, "用例没有配置任何断言，无法判定通过与否"));
            return new Verdict(false, scores, "缺少断言");
        }

        String text = textOf(outcome.output());
        Iterator<Map.Entry<String, JsonNode>> fields = expect.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            String rule = entry.getKey();
            JsonNode value = entry.getValue();
            switch (rule) {
                case RULE_STATUS -> scores.add(scoreStatus(value, outcome.status()));
                case RULE_CONTAINS -> scores.add(scoreContains(text, value));
                case RULE_NOT_CONTAINS -> scores.add(scoreNotContains(text, value));
                case RULE_REGEX -> scores.add(scoreRegex(text, value));
                case RULE_JSON_SCHEMA -> scores.add(scoreJsonSchema(outcome.output(), value));
                case RULE_MAX_DURATION -> scores.add(scoreMaxDuration(outcome.durationMs(), value));
                case RULE_MAX_TOKENS -> scores.add(scoreMaxTokens(outcome.tokens(), value));
                case RULE_ERROR_CONTAINS -> scores.add(scoreErrorContains(outcome.error(), value));
                default -> scores.add(new Score(rule,
                        false, "未识别的断言 " + rule + "，可用的有：statusEquals/contains/notContains/regex/jsonSchema/maxDurationMs/maxTokens/errorContains"));
            }
        }

        boolean passed = scores.stream().allMatch(Score::passed);
        long failedCount = scores.stream().filter(s -> !s.passed()).count();
        String summary = passed
                ? "全部 " + scores.size() + " 条断言通过"
                : failedCount + "/" + scores.size() + " 条断言未通过：" + failedRuleNames(scores);
        return new Verdict(passed, scores, summary);
    }

    private Score scoreStatus(JsonNode value, String actualStatus) {
        String expected = value.asText("");
        boolean ok = expected.equals(actualStatus);
        return new Score(RULE_STATUS, ok, ok
                ? "状态符合期望：" + expected
                : "状态不符：期望 " + expected + "，实际 " + actualStatus);
    }

    private Score scoreContains(String text, JsonNode value) {
        String keyword = value.asText("");
        boolean ok = text.contains(keyword);
        return new Score(RULE_CONTAINS, ok, ok
                ? "输出包含「" + keyword + "」"
                : "输出不含「" + keyword + "」，实际输出：" + preview(text));
    }

    private Score scoreNotContains(String text, JsonNode value) {
        String keyword = value.asText("");
        boolean ok = !text.contains(keyword);
        return new Score(RULE_NOT_CONTAINS, ok, ok
                ? "输出不含「" + keyword + "」"
                : "输出不应包含「" + keyword + "」，实际输出：" + preview(text));
    }

    private Score scoreRegex(String text, JsonNode value) {
        String expr = value.asText("");
        Pattern pattern;
        try {
            pattern = Pattern.compile(expr);
        } catch (PatternSyntaxException ex) {
            // 正则写错算用例配置错误，不能让它「一条都没匹配」慢慢漂着
            return new Score(RULE_REGEX, false, "正则表达式非法：" + ex.getDescription());
        }
        boolean ok = pattern.matcher(text).find();
        return new Score(RULE_REGEX, ok, ok
                ? "输出匹配正则 /" + expr + "/"
                : "输出不匹配正则 /" + expr + "/，实际输出：" + preview(text));
    }

    /**
     * 只校验「必填字段存在 + 类型对得上」这个子集。
     *
     * 完整 JSON Schema 校验需要引入额外依赖，而评测里真正会写错的也就是这两点：
     * 输出少了字段，或者字段类型从字符串变成了对象。
     */
    private Score scoreJsonSchema(JsonNode output, JsonNode schema) {
        if (output == null || output.isNull()) {
            return new Score(RULE_JSON_SCHEMA, false, "运行没有输出，无法校验结构");
        }
        JsonNode required = schema.get("required");
        JsonNode properties = schema.get("properties");
        if (required != null && required.isArray()) {
            for (JsonNode field : required) {
                if (!output.has(field.asText())) {
                    return new Score(RULE_JSON_SCHEMA, false,
                            "输出缺少必填字段 " + field.asText() + "，实际输出：" + preview(textOf(output)));
                }
            }
        }
        if (properties != null && properties.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = properties.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                JsonNode actual = output.get(entry.getKey());
                if (actual == null) {
                    continue;
                }
                String expectedType = entry.getValue().path("type").asText("");
                if (expectedType.isEmpty()) {
                    continue;
                }
                if (!typeMatches(expectedType, actual)) {
                    return new Score(RULE_JSON_SCHEMA, false,
                            "字段 " + entry.getKey() + " 类型不符：期望 " + expectedType + "，实际 " + actual.getNodeType());
                }
            }
        }
        return new Score(RULE_JSON_SCHEMA, true, "输出结构符合预期");
    }

    private boolean typeMatches(String expectedType, JsonNode actual) {
        return switch (expectedType) {
            case "string" -> actual.isTextual();
            case "number" -> actual.isNumber();
            case "integer" -> actual.isIntegralNumber();
            case "boolean" -> actual.isBoolean();
            case "object" -> actual.isObject();
            case "array" -> actual.isArray();
            case "null" -> actual.isNull();
            default -> false;
        };
    }

    private Score scoreMaxDuration(Integer durationMs, JsonNode value) {
        long limit = value.asLong(-1);
        if (limit <= 0) {
            return new Score(RULE_MAX_DURATION, false, "maxDurationMs 必须是正数，实际配置：" + value);
        }
        int actual = durationMs == null ? 0 : durationMs;
        boolean ok = actual <= limit;
        return new Score(RULE_MAX_DURATION, ok, ok
                ? "耗时 " + actual + "ms 未超上限 " + limit + "ms"
                : "耗时 " + actual + "ms 超过上限 " + limit + "ms");
    }

    private Score scoreMaxTokens(Long tokens, JsonNode value) {
        long limit = value.asLong(-1);
        if (limit <= 0) {
            return new Score(RULE_MAX_TOKENS, false, "maxTokens 必须是正数，实际配置：" + value);
        }
        long actual = tokens == null ? 0 : tokens;
        boolean ok = actual <= limit;
        return new Score(RULE_MAX_TOKENS, ok, ok
                ? "消耗 " + actual + " token 未超上限 " + limit
                : "消耗 " + actual + " token 超过上限 " + limit);
    }

    /**
     * 断言「这次调用应该失败，且错误信息里带着某段话」。
     *
     * 插件评测里最值得测的恰恰是坏入参：工具不该 200 返回一段假的成功，
     * 而应该被入参校验挡住。这条断言让「期望失败」也能算通过，否则
     * 失败用例永远红着，等于没人会去配。
     */
    private Score scoreErrorContains(String error, JsonNode value) {
        String keyword = value.asText("");
        String actual = error == null ? "" : error;
        boolean ok = !actual.isEmpty() && actual.contains(keyword);
        return new Score(RULE_ERROR_CONTAINS, ok, ok
                ? "错误信息包含「" + keyword + "」"
                : "错误信息不含「" + keyword + "」，实际错误：" + preview(actual) + (actual.isEmpty() ? "（本次调用没有报错）" : ""));
    }

    private String textOf(JsonNode output) {
        if (output == null || output.isNull()) {
            return "";
        }
        return output.isTextual() ? output.asText() : output.toString();
    }

    private String preview(String text) {
        if (text == null) {
            return "(空)";
        }
        return text.length() <= 200 ? text : text.substring(0, 200) + "…";
    }

    /**
     * 列出所有未通过的断言名，而不是只取第一条。
     * 只报第一条会让人以为改完它就好了，实际后面还有几条也红着。
     */
    private String failedRuleNames(List<Score> scores) {
        return scores.stream().filter(s -> !s.passed())
                .map(Score::rule).collect(Collectors.joining("、"));
    }

    /**
     * 把断言明细转成可落库的 JSONB 数组，前端直接渲染成表格。
     */
    public JsonNode toJson(List<Score> scores) {
        ArrayNode array = objectMapper.createArrayNode();
        for (Score score : scores) {
            ObjectNode node = array.addObject();
            node.put("rule", score.rule());
            node.put("passed", score.passed());
            node.put("detail", score.detail());
        }
        return array;
    }
}
