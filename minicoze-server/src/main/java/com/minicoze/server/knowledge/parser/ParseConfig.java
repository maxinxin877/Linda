package com.minicoze.server.knowledge.parser;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 解析增强配置：内容清洗 + 表格双版本 + 上下文增强。
 *
 * 五个字段全是布尔，缺省 false（全关）。存量库 {@code parse_config IS NULL}
 * 表示「什么都没开」，行为与上线前逐字节一致，不需要 reparse。
 *
 * 读库路径不复用请求校验（{@code ChunkConfig.fromMap} 的教训）：
 * 库里的形态是「事实」，请求的形态是「意图」，用同一套解析读库，
 * 脏数据会静默变成另一种语义。这里只做「宽松求值」，不做「合法性判断」。
 */
public record ParseConfig(
        boolean removeHeaderFooter,
        boolean removePageNumbers,
        boolean removeDuplicateBlocks,
        boolean tableDualVersion,
        boolean contextEnhancement) {

    /** 全关：与上线前行为一致 */
    public static ParseConfig defaults() {
        return new ParseConfig(false, false, false, false, false);
    }

    /** 从数据库里的 JSONB 读回配置；null / 空 map 返回 null（交调用方回落） */
    public static ParseConfig fromMap(Map<String, Object> map) {
        if (map == null || map.isEmpty()) {
            return null;
        }
        return new ParseConfig(
                bool(map.get("removeHeaderFooter")),
                bool(map.get("removePageNumbers")),
                bool(map.get("removeDuplicateBlocks")),
                bool(map.get("tableDualVersion")),
                bool(map.get("contextEnhancement")));
    }

    /** 落库形态：五字段齐全，前端可直接回显 */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("removeHeaderFooter", removeHeaderFooter);
        map.put("removePageNumbers", removePageNumbers);
        map.put("removeDuplicateBlocks", removeDuplicateBlocks);
        map.put("tableDualVersion", tableDualVersion);
        map.put("contextEnhancement", contextEnhancement);
        return map;
    }

    /** 宽松求值：null / 非布尔一律 false，字符串 "true" 也认 */
    private static boolean bool(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof String s) {
            return "true".equalsIgnoreCase(s.trim());
        }
        return false;
    }
}
