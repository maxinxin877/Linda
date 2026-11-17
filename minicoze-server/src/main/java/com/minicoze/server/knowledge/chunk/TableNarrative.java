package com.minicoze.server.knowledge.chunk;

import java.util.ArrayList;
import java.util.List;

/**
 * 表格的自然语言化：把渲染后的 Markdown 表格反解成「表头：值」的行描述。
 *
 * 为什么需要：embedding 模型读管道表格的效果差 —— 「| A1 | 100 |」这类文本
 * 在向量空间里几乎没有语义。改写成「型号：A1；价格：100」之后，
 * 「A1 有多贵」这类问句才召得回来。
 *
 * 表格内容本身（{@code content}）保持不变 —— 人读的那份必须是表格。
 */
public class TableNarrative {

    /**
     * 把切片正文里的表格部分转成自然语言描述。
     *
     * @param content 切片正文（可能含标题链前缀）
     * @return 自然语言描述；没有表格或没有数据行时返回 null（调用方回退 content）
     */
    public String toNarrative(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        String[] lines = content.split("\n", -1);
        int start = -1;
        int separator = -1;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (start < 0) {
                if (isRow(line)) {
                    start = i;
                }
                continue;
            }
            if (isSeparator(line)) {
                separator = i;
                break;
            }
            // 表头之后紧跟的不是分隔行 → 不是表格
            if (!isRow(line)) {
                return null;
            }
        }
        if (start < 0 || separator < 0) {
            return null;
        }
        List<String> headers = splitRow(lines[start]);
        List<String> rows = new ArrayList<>();
        for (int i = separator + 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) {
                continue;
            }
            if (!isRow(line)) {
                break;
            }
            rows.add(line);
        }
        if (rows.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (String row : rows) {
            List<String> cells = splitRow(row);
            List<String> parts = new ArrayList<>();
            for (int i = 0; i < headers.size() && i < cells.size(); i++) {
                String header = headers.get(i);
                String value = cells.get(i);
                if (header.isEmpty() || value.isEmpty()) {
                    continue;
                }
                parts.add(header + "：" + value);
            }
            if (parts.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(String.join("；", parts));
        }
        if (sb.length() == 0) {
            return null;
        }
        // 前缀（标题链）保留
        String prefix = joinLines(lines, 0, start);
        return prefix.isEmpty() ? sb.toString() : prefix + sb;
    }

    /** 是表格行：竖线开头结尾 */
    private boolean isRow(String line) {
        return line.length() >= 2 && line.startsWith("|") && line.endsWith("|");
    }

    /** 是分隔行：|---|---| 形态 */
    private boolean isSeparator(String line) {
        if (!isRow(line)) {
            return false;
        }
        String inner = line.substring(1, line.length() - 1);
        // 分隔行只由 | - : 和空格组成（|---|--- 这种两段式也常见）
        return inner.replaceAll("[|\\-: ]", "").isEmpty() && inner.contains("-");
    }

    /** 拆一行单元格 */
    private List<String> splitRow(String line) {
        String inner = line.trim();
        inner = inner.substring(1, inner.length() - 1);
        List<String> cells = new ArrayList<>();
        for (String cell : inner.split("\\|", -1)) {
            cells.add(cell.trim());
        }
        return cells;
    }

    /** 取 [from, to) 范围的行文本 */
    private String joinLines(String[] lines, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            sb.append(lines[i]).append('\n');
        }
        return sb.toString();
    }
}
