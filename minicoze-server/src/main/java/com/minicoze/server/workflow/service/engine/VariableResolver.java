package com.minicoze.server.workflow.service.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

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
            String replacement = "";

            if (nodeOutput != null && !nodeOutput.trim().isEmpty()) {
                try {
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
                        replacement = nodeOutput;
                    }
                } catch (Exception e) {
                    replacement = nodeOutput;
                }
            }

            // 🌟 核心救星：转义 JSON 特殊字符（双引号、反斜杠、换行符）
            // 这能保证无论替换进去的是多复杂的 JSON，都不会破坏外层结构！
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