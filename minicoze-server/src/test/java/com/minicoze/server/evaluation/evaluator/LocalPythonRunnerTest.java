package com.minicoze.server.evaluation.evaluator;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 本地 python 执行器的单测。
 *
 * <p>依赖本机有 python，没有就整体跳过（用 {@link Assumptions}）——
 * 把测试红掉没有意义：这些用例验的是「我们注入的驱动代码对不对」，
 * 不是「这台机器装没装 python」。
 *
 * <p>环境变量 {@code MINICOZE_EVAL_PYTHON} 可指定解释器，默认用 PATH 里的 python。
 */
class LocalPythonRunnerTest {

    private static final String SIMPLE_OK = """
            def evaluate(input_text, expected_output, actual_output):
                if "7" in actual_output:
                    return 1, "包含退货期限"
                return 0, "未包含退货期限"
            """;

    private LocalPythonRunner runner;

    /** python 可用才跑；顺带把版本打到日志里，出问题好定位 */
    private static boolean pythonAvailable() {
        try {
            Process p = new ProcessBuilder(python(), "--version")
                    .redirectErrorStream(true).start();
            boolean done = p.waitFor(10, TimeUnit.SECONDS);
            if (!done) {
                p.destroyForcibly();
                return false;
            }
            return p.exitValue() == 0;
        } catch (Exception ex) {
            return false;
        }
    }

    private static String python() {
        String configured = System.getenv("MINICOZE_EVAL_PYTHON");
        return configured == null || configured.isBlank() ? "python" : configured;
    }

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue(pythonAvailable(), "本机没有可用的 python，跳过代码评估器用例");
        runner = new LocalPythonRunner(python(), 30);
    }

    @Test
    @DisplayName("正常打分：命中条件返回 1 与理由")
    void returnsScoreAndReason() {
        CodeEvaluatorRunner.Outcome outcome =
                runner.run(SIMPLE_OK, "签收后能退吗", "7 日内可退", "7 日内可无理由退货");
        assertEquals(0, outcome.score().compareTo(BigDecimal.ONE));
        assertEquals("包含退货期限", outcome.reason());
    }

    @Test
    @DisplayName("中文入参与中文返回都不乱码")
    void handlesChinese() {
        String code = """
                def evaluate(input_text, expected_output, actual_output):
                    return 1, "输入是：" + input_text + "；预期是：" + expected_output
                """;
        CodeEvaluatorRunner.Outcome outcome =
                runner.run(code, "签收后能退吗", "7 日内可退", "答");
        // 这一条正是当初踩过的坑：python 在 Windows 上默认 GBK，
        // 不显式 reconfigure 的话这里会是乱码
        assertTrue(outcome.reason().contains("签收后能退吗"), "入参中文应原样到达脚本");
        assertTrue(outcome.reason().contains("7 日内可退"), "预期输出中文应原样到达脚本");
    }

    @Test
    @DisplayName("脚本抛异常时失败，并把异常信息带回来")
    void scriptExceptionFails() {
        String code = """
                def evaluate(input_text, expected_output, actual_output):
                    raise ValueError("我就是想报错")
                """;
        CodeEvaluatorRunner.CodeEvalException ex = assertThrows(
                CodeEvaluatorRunner.CodeEvalException.class,
                () -> runner.run(code, "问", "预", "答"));
        assertTrue(ex.getMessage().contains("我就是想报错"));
    }

    @Test
    @DisplayName("返回值不是二元组时失败")
    void nonTupleResultFails() {
        String code = """
                def evaluate(input_text, expected_output, actual_output):
                    return "不是元组"
                """;
        assertThrows(CodeEvaluatorRunner.CodeEvalException.class,
                () -> runner.run(code, "问", "预", "答"));
    }

    @Test
    @DisplayName("语法错误时失败，不抛未捕获的异常到上层")
    void syntaxErrorFails() {
        String code = "def evaluate(: ";
        assertThrows(CodeEvaluatorRunner.CodeEvalException.class,
                () -> runner.run(code, "问", "预", "答"));
    }

    @Test
    @DisplayName("空代码直接失败")
    void blankCodeFails() {
        assertThrows(CodeEvaluatorRunner.CodeEvalException.class,
                () -> runner.run("   ", "问", "预", "答"));
    }

    @Test
    @DisplayName("脚本自己 print 的内容不影响结果解析")
    void ignoresUserStdout() {
        String code = """
                print("调试输出：开始打分")
                def evaluate(input_text, expected_output, actual_output):
                    print("调试输出：打分中")
                    return 1, "ok"
                """;
        CodeEvaluatorRunner.Outcome outcome = runner.run(code, "问", "预", "答");
        assertEquals(0, outcome.score().compareTo(BigDecimal.ONE));
    }

    @Test
    @DisplayName("超时会被强制结束并报超时")
    void timeoutKillsProcess() {
        LocalPythonRunner shortTimeout = new LocalPythonRunner(python(), 2);
        String code = """
                import time
                def evaluate(input_text, expected_output, actual_output):
                    time.sleep(30)
                    return 1, "永远到不了这里"
                """;
        long start = System.currentTimeMillis();
        CodeEvaluatorRunner.CodeEvalException ex = assertThrows(
                CodeEvaluatorRunner.CodeEvalException.class,
                () -> shortTimeout.run(code, "问", "预", "答"));
        long cost = System.currentTimeMillis() - start;
        assertTrue(ex.getMessage().contains("超时"));
        // 不能真的等满 30 秒
        assertTrue(cost < 15000, "超时控制没生效，实际耗时 " + cost + "ms");
    }
}
