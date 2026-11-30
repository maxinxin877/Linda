package com.minicoze.server.evaluation.evaluator;

import java.math.BigDecimal;

/**
 * 代码评估器的执行入口。
 *
 * <p>抽成接口是为了让「怎么执行用户代码」可替换：当前是
 * {@link LocalPythonRunner}（起本地 python 进程），
 * 将来要换成 E2B 之类的真沙箱，只加一个实现类即可，业务代码不动。
 *
 * <p><b>安全边界</b>：本地实现只做「防误用」，不做「防恶意」——
 * 它能挡住误 import 网络库、误调 {@code os.system}，挡不住有意为之的逃逸。
 * 若将来测评要对非信任用户开放，必须换成隔离环境。
 */
public interface CodeEvaluatorRunner {

    /**
     * 执行用户写的打分函数。
     *
     * <p>约定：用户代码必须定义 {@code evaluate(input_text, expected_output, actual_output)}，
     * 返回 {@code (score, reason)} 二元组。
     *
     * @return 分数与理由
     * @throws CodeEvalException 语法错误、函数缺失、超时、抛异常、返回值不合法
     */
    Outcome run(String code, String inputText, String expectedOutput, String actualOutput);

    record Outcome(BigDecimal score, String reason) {
    }

    /** 执行失败；调用方记成该评估结果的 failed，不影响其他评估器 */
    class CodeEvalException extends RuntimeException {
        public CodeEvalException(String message) {
            super(message);
        }
    }
}
