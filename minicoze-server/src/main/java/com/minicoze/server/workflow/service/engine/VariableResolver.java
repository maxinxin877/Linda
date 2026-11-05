package com.minicoze.server.workflow.service.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException; // 引入你们的统一异常

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class VariableResolver {

    private static final Pattern VAR_PATTERN = Pattern.compile("\\{\\{\\s*([a-zA-Z0-9_]+)\\.([a-zA-Z0-9_]+)\\s*\\}\\}");
    private static final ObjectMapper mapper = new ObjectMapper();

    public static String resolve(String template, Map<String, String> context) {
        if (template == null || !template.contains("{{")) return template;

        Matcher matcher = VAR_PATTERN.matcher(template);
        StringBuffer sb = new StringBuffer();

        while (matcher.find()) {
            String nodeId = matcher.group(1);
            String field = matcher.group(2);
            String nodeOutput = context.get(nodeId);
            String replacement = null; // 🌟 初始设为 null，用来判断是否没找到

            // 1. 如果上游节点根本不存在，或者输出为空
            if (nodeOutput == null || nodeOutput.trim().isEmpty()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "变量解析失败：节点 [" + nodeId + "] 尚未执行或输出为空");
            }

            try {
                // 2. 如果上游输出是 JSON 字符串
                if (nodeOutput.trim().startsWith("{")) {
                    JsonNode rootNode = mapper.readTree(nodeOutput);

                    if ("output".equals(field) && !rootNode.has("output")) {
                        replacement = rootNode.toString();
                    }
                    else if (rootNode.has(field)) {
                        JsonNode targetNode = rootNode.get(field);
                        if (targetNode.isTextual()) {
                            replacement = targetNode.asText();
                        } else {
                            replacement = targetNode.toString();
                        }
                    }
                } else {
                    // 3. 如果上游只是普通字符串，直接替换
                    replacement = nodeOutput;
                }
            } catch (Exception e) {
                // 如果解析失败，按普通字符串处理
                replacement = nodeOutput;
            }

            if (replacement == null) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "变量解析失败：节点 [" + nodeId + "] 的输出中找不到字段 [" + field + "]");
            }

            // 转义 JSON 特殊字符（双引号、反斜杠、换行符）
            String safeReplacement = replacement
                    .replace("\\", "\\\\")
                    .replace("\"", "\\\"")
                    .replace("\n", "\\n")
                    .replace("\r", "");

            matcher.appendReplacement(sb, Matcher.quoteReplacement(safeReplacement));
        }
        matcher.appendTail(sb);

        System.out.println("✨ 变量替换结果: " + sb.toString());
        return sb.toString();
    }
}