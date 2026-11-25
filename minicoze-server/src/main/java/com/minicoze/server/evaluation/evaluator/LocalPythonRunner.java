package com.minicoze.server.evaluation.evaluator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 用本地 python 进程执行用户的打分函数。
 *
 * <p><b>不是安全沙箱</b>，只防误用：
 * <ul>
 *   <li>{@code -I} 隔离模式：忽略 PYTHON* 环境变量、不把脚本目录加进 sys.path</li>
 *   <li>{@code -S} 不加载 site-packages：用户脚本 import 不到第三方库</li>
 *   <li>前导代码把 socket / subprocess / ctypes / urllib 等置空，误用直接 ImportError</li>
 *   <li>{@code os.system} / {@code os.popen} 置空</li>
 *   <li>硬超时，超时后 {@code destroyForcibly}</li>
 * </ul>
 * 有意为之的逃逸挡不住（比如用 ctypes 绕过、读文件系统）。要真隔离必须换容器级方案。
 *
 * <p><b>为什么每条单独起进程</b>：复用一个常驻进程会快很多（省掉约 0.5 秒解释器启动），
 * 但一条脚本死循环就会卡住整个批次的后续条目，且脚本之间能通过全局变量互相污染。
 * 一次实验最多几百条，独立进程的代价可以接受。
 */
@Component
public class LocalPythonRunner implements CodeEvaluatorRunner {

    private static final Logger log = LoggerFactory.getLogger(LocalPythonRunner.class);

    /** 前导加固代码。用户脚本拼在它后面执行 */
    private static final String PREAMBLE = """
            import sys as _sys

            # 编码必须显式设成 UTF-8。
            # Windows 上 python 的 stdin/stdout 默认跟随系统代码页（中文环境是 cp936），
            # 而我们这边按 UTF-8 写 stdin、按 UTF-8 读 stdout，
            # 不设就会出现「入参中文变问号、返回的中文理由变乱码」。
            try:
                _sys.stdin.reconfigure(encoding="utf-8")
                _sys.stdout.reconfigure(encoding="utf-8")
                _sys.stderr.reconfigure(encoding="utf-8")
            except Exception:
                pass

            # 误用防护：把这些模块置空，import 时直接 ImportError
            for _m in ("socket", "subprocess", "ctypes", "urllib", "http", "ftplib",
                       "telnetlib", "smtplib", "requests", "asyncio", "multiprocessing"):
                _sys.modules[_m] = None
            import os as _os
            _os.system = None
            _os.popen = None
            _os.execv = None
            _os.spawnv = None
            """;

    /**
     * 驱动代码：从 stdin 读 JSON 入参，调 evaluate，把结果打成一行 JSON。
     *
     * <p>用 stdin 而不是命令行参数：条目正文可能上万字符，
     * 命令行会被系统长度限制截断，还要处理引号转义。
     */
    private static final String DRIVER = """

            # ---- 以下由测评服务注入，不属于用户脚本 ----
            def __eval_driver__():
                import json as _json
                try:
                    _raw = _sys.stdin.read()
                    _data = _json.loads(_raw)
                    _result = evaluate(
                        _data.get("input") or "",
                        _data.get("expected") or "",
                        _data.get("actual") or "",
                    )
                    if not isinstance(_result, (tuple, list)) or len(_result) < 1:
                        print(_json.dumps({"ok": False,
                              "error": "evaluate 必须返回 (score, reason) 二元组"}, ensure_ascii=False))
                        return
                    _score = float(_result[0])
                    _reason = str(_result[1]) if len(_result) > 1 else ""
                    print(_json.dumps({"ok": True, "score": _score, "reason": _reason},
                                      ensure_ascii=False))
                except Exception as _e:
                    print(_json.dumps({"ok": False,
                          "error": type(_e).__name__ + ": " + str(_e)}, ensure_ascii=False))

            __eval_driver__()
            """;

    private static final Pattern SCORE_LINE = Pattern.compile("\"score\"\\s*:\\s*(-?[0-9.]+)");
    private static final Pattern ERROR_LINE = Pattern.compile("\"error\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern REASON_LINE = Pattern.compile("\"reason\"\\s*:\\s*\"(.*)\"");
    private static final Pattern OK_TRUE = Pattern.compile("\"ok\"\\s*:\\s*true");

    private final String pythonExecutable;
    private final int timeoutSeconds;

    public LocalPythonRunner(
            @Value("${minicoze.eval.python-executable:python}") String pythonExecutable,
            @Value("${minicoze.eval.code-timeout-seconds:30}") int timeoutSeconds) {
        this.pythonExecutable = pythonExecutable;
        this.timeoutSeconds = timeoutSeconds;
    }

    @Override
    public Outcome run(String code, String inputText, String expectedOutput, String actualOutput) {
        if (code == null || code.isBlank()) {
            throw new CodeEvalException("打分代码为空");
        }
        Path script = null;
        try {
            script = Files.createTempFile("eval-code-", ".py");
            Files.writeString(script, PREAMBLE + "\n" + code + "\n" + DRIVER,
                    StandardCharsets.UTF_8);

            ProcessBuilder pb = new ProcessBuilder(
                    pythonExecutable, "-I", "-S", script.toAbsolutePath().toString());
            pb.redirectErrorStream(false);
            Process process = pb.start();

            String stdin = toJson(inputText, expectedOutput, actualOutput);
            try (OutputStream os = process.getOutputStream()) {
                os.write(stdin.getBytes(StandardCharsets.UTF_8));
                os.flush();
            }

            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw new CodeEvalException("执行超时（" + timeoutSeconds + " 秒）");
            }

            String stdout = readAll(process.getInputStream());
            String stderr = readAll(process.getErrorStream());

            if (process.exitValue() != 0) {
                // 语法错误、evaluate 未定义等都会走到这里，stderr 是 python 的原文
                throw new CodeEvalException("脚本执行失败：" + firstLines(stderr, 3));
            }
            return parse(stdout, stderr);
        } catch (IOException ex) {
            log.warn("[eval] 启动 python 失败 executable={} reason={}",
                    pythonExecutable, ex.getClass().getSimpleName());
            throw new CodeEvalException("无法启动 python（检查 minicoze.eval.python-executable 配置）");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new CodeEvalException("执行被中断");
        } finally {
            if (script != null) {
                try {
                    Files.deleteIfExists(script);
                } catch (IOException ignored) {
                    // 临时文件删不掉不影响结果，系统会回收
                }
            }
        }
    }

    private Outcome parse(String stdout, String stderr) {
        // 用户脚本可能自己 print 内容，所以只看最后一个带 ok 标记的行
        String resultLine = null;
        for (String line : stdout.split("\\R")) {
            if (line.contains("\"ok\"")) {
                resultLine = line;
            }
        }
        if (resultLine == null) {
            throw new CodeEvalException("脚本没有输出结果：" + firstLines(stderr, 3));
        }
        if (OK_TRUE.matcher(resultLine).find()) {
            Matcher sm = SCORE_LINE.matcher(resultLine);
            if (!sm.find()) {
                throw new CodeEvalException("结果里没有 score 字段");
            }
            BigDecimal score;
            try {
                score = new BigDecimal(sm.group(1));
            } catch (NumberFormatException ex) {
                throw new CodeEvalException("score 不是合法数字：" + sm.group(1));
            }
            String reason = null;
            Matcher rm = REASON_LINE.matcher(resultLine);
            if (rm.find()) {
                reason = rm.group(1);
            }
            return new Outcome(score, reason);
        }
        Matcher em = ERROR_LINE.matcher(resultLine);
        throw new CodeEvalException(em.find() ? em.group(1) : "评估函数执行失败");
    }

    /** 手工拼 JSON：入参里可能有引号、换行、反斜杠，必须转义 */
    private String toJson(String input, String expected, String actual) {
        return "{\"input\":" + quote(input)
                + ",\"expected\":" + quote(expected)
                + ",\"actual\":" + quote(actual) + "}";
    }

    private String quote(String value) {
        if (value == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(value.length() + 16);
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    private String readAll(java.io.InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }

    /** 取前几行做错误摘要：python 的 traceback 很长，全塞进 errorMessage 会超列宽 */
    private String firstLines(String text, int count) {
        if (text == null || text.isBlank()) {
            return "（无输出）";
        }
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\\R")) {
            if (!line.isBlank()) {
                lines.add(line.trim());
            }
            if (lines.size() >= count) {
                break;
            }
        }
        String joined = String.join(" | ", lines);
        return joined.length() > 400 ? joined.substring(0, 400) : joined;
    }
}
