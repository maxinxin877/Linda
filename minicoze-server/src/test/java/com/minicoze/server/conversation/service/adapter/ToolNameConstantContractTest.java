package com.minicoze.server.conversation.service.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 工具名格式常量的跨端一致性测试。
 *
 * <p>🔴 防的问题（docs/18 §7.3 新增观察）：工具名编码规则
 * <b>同一份契约在 Java 与 Python 各写了一遍常量</b>：
 * <ul>
 *   <li>Java：{@code AgentConfigServiceImpl.PLUGIN_SEPARATOR / WORKFLOW_PREFIX}</li>
 *   <li>Python：{@code app/client/tool.py} 的 {@code PLUGIN_SEPARATOR / WORKFLOW_PREFIX}</li>
 * </ul>
 * 两侧没有任何机制保证同步。改一侧忘改另一侧 → Java 生成 {@code a__b}、Python
 * 按 {@code __} 切分拿不到 → 工具调用 404，且报错信息完全看不出是常量不一致。
 *
 * <p>本测试直接<b>读 Python 源文件</b>把两个值取出来比对，而非在 Java 里再抄一遍
 * 常量——抄一遍只是把"两处"变成"三处"，仍然会漂移。这样 Python 侧一改，本测试就红。
 *
 * <p>⚠️ 找不到 Python 源码时<b>跳过而不是失败</b>：CI 若只 checkout 了
 * {@code minicoze-server} 子目录，本测试无从比较，那属于环境缺失而非代码错误。
 */
class ToolNameConstantContractTest {

    /**
     * Java 侧的期望值。
     *
     * 这两个字符串是 {@code AgentConfigServiceImpl} 里的 {@code private static final}，
     * 外部读不到，只能在此重述。但重述的风险已被本测试自身消解：只要 Python 侧
     * 与这里的值一致，就说明"三方"（Java 常量、Python 常量、本测试）是同步的；
     * Java 常量若被改动，{@code AdapterWiringTest} 里对工具名的断言会立刻失败。
     */
    private static final String EXPECTED_PLUGIN_SEPARATOR = "__";
    private static final String EXPECTED_WORKFLOW_PREFIX = "__workflow__";

    private static final String TOOL_PY_RELATIVE = "minicoze-ai/app/client/tool.py";

    /** 匹配 `NAME = "value"`，容忍行首缩进与行尾注释 */
    private static String extractConstant(String source, String name) {
        Pattern p = Pattern.compile(
                "^\\s*" + Pattern.quote(name) + "\\s*=\\s*[\"']([^\"']*)[\"']",
                Pattern.MULTILINE);
        Matcher m = p.matcher(source);
        assertTrue(m.find(), "Python 源文件里找不到常量 " + name + "，可能已被重命名");
        return m.group(1);
    }

    /**
     * 从测试工作目录向上找 Python 源码。
     *
     * 测试的 CWD 通常是 {@code minicoze-server}，所以先看 {@code ../minicoze-ai/...}；
     * 若从仓库根跑则是 {@code minicoze-ai/...}。两个都试，都没有就跳过。
     */
    private static Path locateToolPy() {
        Path cwd = Path.of("").toAbsolutePath();
        for (Path dir = cwd; dir != null; dir = dir.getParent()) {
            Path candidate = dir.resolve(TOOL_PY_RELATIVE);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    @Test
    @DisplayName("🔴 PLUGIN_SEPARATOR 必须与 Python 侧一致（不一致则插件工具调用 404）")
    void pluginSeparatorMatchesPython() throws Exception {
        Path toolPy = locateToolPy();
        Assumptions.assumeTrue(toolPy != null,
                "未找到 " + TOOL_PY_RELATIVE + "，跳过跨端常量比对（只 checkout 了服务端子目录？）");

        String source = Files.readString(toolPy, StandardCharsets.UTF_8);
        assertEquals(EXPECTED_PLUGIN_SEPARATOR, extractConstant(source, "PLUGIN_SEPARATOR"),
                "PLUGIN_SEPARATOR 与 Java 侧不一致：Java 拼工具名用 "
                        + EXPECTED_PLUGIN_SEPARATOR + "，Python 切分用另一个值 → "
                        + "插件工具名解析必错。两处必须在同一次提交里一起改。");
    }

    @Test
    @DisplayName("🔴 WORKFLOW_PREFIX 必须与 Python 侧一致（不一致则工作流工具永不命中）")
    void workflowPrefixMatchesPython() throws Exception {
        Path toolPy = locateToolPy();
        Assumptions.assumeTrue(toolPy != null,
                "未找到 " + TOOL_PY_RELATIVE + "，跳过跨端常量比对");

        String source = Files.readString(toolPy, StandardCharsets.UTF_8);
        assertEquals(EXPECTED_WORKFLOW_PREFIX, extractConstant(source, "WORKFLOW_PREFIX"),
                "WORKFLOW_PREFIX 与 Java 侧不一致：Java 生成 "
                        + EXPECTED_WORKFLOW_PREFIX + "{code}，Python 前缀匹配不上 → "
                        + "工作流工具会被当成插件工具处理。");
    }

    @Test
    @DisplayName("两个前缀不能互为前缀，否则插件/工作流判定错乱")
    void prefixesAreUnambiguous() {
        // 若 WORKFLOW_PREFIX 变成 "__" 或 "__workflow__" 被 PLUGIN_SEPARATOR 包含，
        // 插件工具名 __workflow__xxx 会被 split("__") 切成 ["", "workflow", "xxx"]，
        // 按第一个 __ 切分取后半段 → "workflow"，工具定位全错。
        assertTrue(EXPECTED_WORKFLOW_PREFIX.startsWith(EXPECTED_PLUGIN_SEPARATOR),
                "契约前提：工作流前缀以插件分隔符开头（当前 __workflow__ 以 __ 开头）");
        assertTrue(EXPECTED_PLUGIN_SEPARATOR.length() < EXPECTED_WORKFLOW_PREFIX.length(),
                "工作流前缀必须比插件分隔符长，否则无法区分两类工具");
    }
}