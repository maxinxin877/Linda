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
        boolean contextEnhancement,
        /** 允许云端 OCR：无文本层/文本过稀的页面发送到云 OCR（按页计费、内容出网） */
        boolean cloudOcr,
        /** 允许视觉模型兜底：OCR 后仍低质量的页面交给 VLM（按量计费）；依赖 cloudOcr */
        boolean cloudVlm,
        /** 视觉模型配置 id（知识库级选择；为空 = 不启用 VLM，即使 cloudVlm=true） */
        Long vlmModelConfigId) {

    /** 全关：与上线前行为一致（也是「不允许云端增强」） */
    public static ParseConfig defaults() {
        return new ParseConfig(false, false, false, false, false, false, false, null);
    }

    /**
     * 兼容构造：只带前五个字段时视为「不允许云端增强」。
     * <p>保留它是为了让既有调用方（清洗/向量内容构建/历史测试）不用因为新增云端开关而改签名。
     */
    public ParseConfig(boolean removeHeaderFooter,
                       boolean removePageNumbers,
                       boolean removeDuplicateBlocks,
                       boolean tableDualVersion,
                       boolean contextEnhancement) {
        this(removeHeaderFooter, removePageNumbers, removeDuplicateBlocks,
                tableDualVersion, contextEnhancement, false, false, null);
    }

    /** 兼容构造：带云端开关但没有视觉模型 id（VLM 视为未选择） */
    public ParseConfig(boolean removeHeaderFooter,
                       boolean removePageNumbers,
                       boolean removeDuplicateBlocks,
                       boolean tableDualVersion,
                       boolean contextEnhancement,
                       boolean cloudOcr,
                       boolean cloudVlm) {
        this(removeHeaderFooter, removePageNumbers, removeDuplicateBlocks,
                tableDualVersion, contextEnhancement, cloudOcr, cloudVlm, null);
    }

    /** 从数据库里的 JSONB 读回配置；null / 空 map 返回 null（交调用方回落） */
    public static ParseConfig fromMap(Map<String, Object> map) {
        if (map == null || map.isEmpty()) {
            return null;
        }
        boolean ocr = bool(map.get("cloudOcr"));
        return new ParseConfig(
                bool(map.get("removeHeaderFooter")),
                bool(map.get("removePageNumbers")),
                bool(map.get("removeDuplicateBlocks")),
                bool(map.get("tableDualVersion")),
                bool(map.get("contextEnhancement")),
                ocr,
                // VLM 依赖 OCR：OCR 没开时 VLM 的开关一律视为关，避免「只开 VLM」这种无效组合
                ocr && bool(map.get("cloudVlm")),
                longValue(map.get("vlmModelConfigId")));
    }

    /** 落库形态：字段齐全，前端可直接回显 */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("removeHeaderFooter", removeHeaderFooter);
        map.put("removePageNumbers", removePageNumbers);
        map.put("removeDuplicateBlocks", removeDuplicateBlocks);
        map.put("tableDualVersion", tableDualVersion);
        map.put("contextEnhancement", contextEnhancement);
        map.put("cloudOcr", cloudOcr);
        map.put("cloudVlm", cloudVlm);
        map.put("vlmModelConfigId", vlmModelConfigId);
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

    /** 宽松求值：数字或数字字符串转为 Long；其它一律 null（脏数据不抛异常） */
    private static Long longValue(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Long.valueOf(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
