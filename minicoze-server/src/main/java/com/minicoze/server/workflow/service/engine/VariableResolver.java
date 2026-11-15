package com.minicoze.server.workflow.service.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 画布变量替换：{@code {{nodeId.field}}} → 上游节点的输出字段。
 *
 * <p><b>为什么要放宽正则</b>：编辑器新建节点的 id 形如 {@code node-1794212347331}
 * （带连字符），而一期只认 {@code [a-zA-Z0-9_]} —— 这类引用<b>匹配不到，也不报错</b>，
 * 模板原样送进模型，用户只看到「结果不对」，排查成本极高。
 * 现在 nodeId 允许除花括号、点、空格外的任意字符，字段支持 {@code a.b.c} 多级。
 *
 * <p><b>为什么解析失败要抛异常</b>：静默保留 {@code {{...}}} 原文，等于把错误推迟到
 * 模型那一侧，报错会变成「模型答非所问」。运行期直接指出「哪个节点、哪个字段」，
 * 才能在画布上定位到那一处配置。
 */
public class VariableResolver {

    /** 语法：{{ nodeId.fieldPath }}；nodeId 不含点，field 允许 a.b.c */
    private static final Pattern VAR_PATTERN =
            Pattern.compile("\\{\\{\\s*([^{}.\\s]+)\\.([^{}\\s]+)\\s*\\}\\}");

    private static final ObjectMapper mapper = new ObjectMapper();

    public static String resolve(String template, Map<String, String> context) {
        if (template == null || !template.contains("{{")) {
            return template;
        }

        Matcher matcher = VAR_PATTERN.matcher(template);
        StringBuffer sb = new StringBuffer();

        while (matcher.find()) {
            String nodeId = matcher.group(1);
            String field = matcher.group(2);
            String expression = "{{" + nodeId + "." + field + "}}";
            String nodeOutput = context.get(nodeId);

            // 上游没跑过 / 跑过但没输出：直接指出是哪个引用，而不是留原样
            if (nodeOutput == null || nodeOutput.isBlank()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "变量解析失败：节点 [" + nodeId + "] 尚未执行或输出为空，" + expression);
            }

            String replacement = extract(nodeId, field, expression, nodeOutput);

            // 转义 JSON 特殊字符：替换发生在 node.data 的 JSON 文本里，
            // 值里带引号或换行不转义会把整个 data 解析炸掉
            String safeReplacement = replacement
                    .replace("\\", "\\\\")
                    .replace("\"", "\\\"")
                    .replace("\n", "\\n")
                    .replace("\r", "");

            matcher.appendReplacement(sb, Matcher.quoteReplacement(safeReplacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /**
     * 找出模板里引用了、但画布上不存在的节点 id。
     *
     * <p>用于保存时校验：运行时才报「节点尚未执行」对用户太晚 —— 他保存的时候
     * 就已经写了一个不存在的 id，应该当场拒绝。
     *
     * @param template    任意一段可能含变量的文本（通常是节点 data 序列化结果）
     * @param knownNodeIds 画布上现有的节点 id 集合
     * @return 缺失的节点 id（去重、保持出现顺序）；无缺失返回空集合
     */
    public static Set<String> findUnknownNodes(String template, Set<String> knownNodeIds) {
        Set<String> unknown = new LinkedHashSet<>();
        if (template == null || !template.contains("{{")) {
            return unknown;
        }
        Matcher matcher = VAR_PATTERN.matcher(template);
        while (matcher.find()) {
            String nodeId = matcher.group(1);
            if (knownNodeIds == null || !knownNodeIds.contains(nodeId)) {
                unknown.add(nodeId);
            }
        }
        return unknown;
    }

    /** 从上游输出里取字段值；取不到抛业务异常（带完整表达式，便于画布定位） */
    private static String extract(String nodeId, String field, String expression, String nodeOutput) {
        String trimmed = nodeOutput.trim();

        // 上游是纯文本（如 start 直接把文本交给下游）：任何字段都取整段，保持旧行为
        if (!trimmed.startsWith("{")) {
            return nodeOutput;
        }

        try {
            JsonNode root = mapper.readTree(trimmed);

            // 兼容写法：{{nodeId.output}} 但上游没有 output 字段时，取整个对象
            if ("output".equals(field) && !root.has("output")) {
                return root.toString();
            }

            JsonNode target = walk(root, field);
            if (target == null) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "变量解析失败：节点 [" + nodeId + "] 的输出中找不到字段 [" + field + "]，" + expression);
            }
            return target.isTextual() ? target.asText() : target.toString();
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            // 上游声称是 JSON 却解析不了：按纯文本处理，不让整个节点因为一段脏输出挂掉
            return nodeOutput;
        }
    }

    /** 按 a.b.c 逐级取值；任一级缺失返回 null */
    private static JsonNode walk(JsonNode root, String fieldPath) {
        JsonNode current = root;
        for (String segment : fieldPath.split("\\.")) {
            if (current == null || segment.isEmpty() || !current.has(segment)) {
                return null;
            }
            current = current.get(segment);
        }
        return current;
    }
}
