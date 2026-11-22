package com.minicoze.server.workflow.service.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 评分器的判定语义。
 *
 * 这些用例真正要防的是「假绿」：断言写错、键名拼错、正则写错时，
 * 评测必须判失败并说明原因，而不是默默算通过 —— 一个会误报的评测比没有评测更糟，
 * 因为团队会照着绿灯交付。
 */
class EvalScorerTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final EvalScorer scorer = new EvalScorer(mapper);

    private EvalScorer.Outcome outcome(String status, String outputJson, Integer durationMs, Long tokens) throws Exception {
        return outcome(status, outputJson, durationMs, tokens, null);
    }

    private EvalScorer.Outcome outcome(String status, String outputJson, Integer durationMs, Long tokens,
                                       String error) throws Exception {
        JsonNode output = outputJson == null ? null : mapper.readTree(outputJson);
        return new EvalScorer.Outcome(status, output, durationMs, tokens, error);
    }

    private JsonNode expect(String json) throws Exception {
        return mapper.readTree(json);
    }

    @Test
    void 状态相符通过_不符给出实际值() throws Exception {
        EvalScorer.Verdict ok = scorer.evaluate(expect("{\"statusEquals\":\"success\"}"),
                outcome("success", "{\"answer\":\"a\"}", 100, 10L));
        assertTrue(ok.passed());

        EvalScorer.Verdict bad = scorer.evaluate(expect("{\"statusEquals\":\"success\"}"),
                outcome("failed", null, 100, 0L));
        assertFalse(bad.passed());
        assertTrue(bad.scores().get(0).detail().contains("实际 failed"),
                "失败详情要写清实际状态，否则看不出是画布坏了还是用例写错了");
    }

    @Test
    void 包含与不包含在整条输出上匹配() throws Exception {
        JsonNode exp = expect("{\"contains\":\"退款\",\"notContains\":\"系统异常\"}");
        assertTrue(scorer.evaluate(exp, outcome("success", "{\"answer\":\"命中退款分支\"}", 10, 0L)).passed());

        EvalScorer.Verdict bad = scorer.evaluate(exp, outcome("success", "{\"answer\":\"系统异常，请重试\"}", 10, 0L));
        assertFalse(bad.passed());
        // 两条断言同时不通过，结论里都要点名：只报第一条会让人以为改完它就绿了
        assertTrue(bad.summary().contains("contains") && bad.summary().contains("notContains"),
                "要指认所有没过关的断言：" + bad.summary());
    }

    @Test
    void 正则非法判失败而不是跳过() throws Exception {
        EvalScorer.Verdict verdict = scorer.evaluate(expect("{\"regex\":\"[unclosed\"}"),
                outcome("success", "{}", 10, 0L));
        assertFalse(verdict.passed());
        assertTrue(verdict.scores().get(0).detail().contains("正则表达式非法"));
    }

    @Test
    void 正则匹配成功() throws Exception {
        assertTrue(scorer.evaluate(expect("{\"regex\":\"\\\\d{4}年\"}"),
                outcome("success", "{\"answer\":\"2026年\"}", 10, 0L)).passed());
    }

    @Test
    void 结构校验缺字段与类型不符都要拦() throws Exception {
        JsonNode exp = expect("{\"jsonSchema\":{\"required\":[\"answer\"],\"properties\":{\"answer\":{\"type\":\"string\"}}}}");

        assertTrue(scorer.evaluate(exp, outcome("success", "{\"answer\":\"hello\"}", 10, 0L)).passed());

        EvalScorer.Verdict missing = scorer.evaluate(exp, outcome("success", "{\"text\":\"hello\"}", 10, 0L));
        assertFalse(missing.passed());
        assertTrue(missing.scores().get(0).detail().contains("缺少必填字段 answer"));

        EvalScorer.Verdict wrongType = scorer.evaluate(exp, outcome("success", "{\"answer\":{\"nested\":true}}", 10, 0L));
        assertFalse(wrongType.passed());
        assertTrue(wrongType.scores().get(0).detail().contains("类型不符"));
    }

    @Test
    void 耗时与token上限_超了才算失败() throws Exception {
        JsonNode exp = expect("{\"maxDurationMs\":1000,\"maxTokens\":100}");

        assertTrue(scorer.evaluate(exp, outcome("success", "{}", 999, 100L)).passed());

        EvalScorer.Verdict slow = scorer.evaluate(exp, outcome("success", "{}", 1001, 50L));
        assertFalse(slow.passed());
        assertTrue(slow.summary().contains("maxDurationMs"));

        EvalScorer.Verdict expensive = scorer.evaluate(exp, outcome("success", "{}", 10, 101L));
        assertFalse(expensive.passed());
        assertTrue(expensive.summary().contains("maxTokens"));
    }

    @Test
    void 上限配成非正数算用例错误() throws Exception {
        EvalScorer.Verdict verdict = scorer.evaluate(expect("{\"maxDurationMs\":0}"),
                outcome("success", "{}", 10, 0L));
        assertFalse(verdict.passed());
        assertTrue(verdict.scores().get(0).detail().contains("必须是正数"));
    }

    @Test
    void 拼错的断言名判失败而不是被忽略() throws Exception {
        // 典型手误：maxDuration 少了 Ms。忽略未知键会让这条用例永远绿灯
        EvalScorer.Verdict verdict = scorer.evaluate(expect("{\"maxDuration\":1000}"),
                outcome("success", "{}", 10, 0L));
        assertFalse(verdict.passed());
        assertTrue(verdict.scores().get(0).detail().contains("未识别的断言"));
    }

    @Test
    void 没有断言的用例不能算通过() throws Exception {
        assertFalse(scorer.evaluate(expect("{}"), outcome("success", "{}", 10, 0L)).passed());
        assertFalse(scorer.evaluate(null, outcome("success", "{}", 10, 0L)).passed());
    }

    @Test
    void 多条断言必须全部通过() throws Exception {
        JsonNode exp = expect("{\"statusEquals\":\"success\",\"contains\":\"退款\",\"maxTokens\":100}");
        EvalScorer.Verdict verdict = scorer.evaluate(exp, outcome("success", "{\"answer\":\"我要退款\"}", 10, 50L));
        assertTrue(verdict.passed());
        assertEquals(3, verdict.scores().size());
        assertEquals(3, scorer.toJson(verdict.scores()).size(), "断言明细要能原样序列化给前端");
    }

    @Test
    void 期望报错的用例_错误信息包含关键词才算通过() throws Exception {
        // 插件评测的主力场景：坏入参应被入参校验挡住，而不是 200 返回假成功
        JsonNode exp = expect("{\"errorContains\":\"缺少必填参数\"}");
        assertTrue(scorer.evaluate(exp, outcome("failed", null, 3, null, "缺少必填参数: city")).passed());
        EvalScorer.Verdict other = scorer.evaluate(exp,
                outcome("failed", null, 3, null, "连接超时"));
        assertFalse(other.passed());
        assertTrue(other.summary().contains("errorContains"));
    }

    @Test
    void 期望报错但本次没报错_必须判失败() throws Exception {
        JsonNode exp = expect("{\"errorContains\":\"缺少必填参数\"}");
        EvalScorer.Verdict silent = scorer.evaluate(exp, outcome("success", "{\"city\":\"杭州\"}", 3, null));
        assertFalse(silent.passed(), "工具本该报错却成功了，不能算通过");
        assertTrue(silent.scores().get(0).detail().contains("没有报错"));
    }
}
