package com.minicoze.server.evaluation.support;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;

import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 测评模块的解析工具：ID 转换与「从模型输出里抠分数」。
 */
public final class ParseSupport {

    private ParseSupport() {
    }

    /** 数字（含小数与负号），用于从自然语言里捞分数 */
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?");

    /**
     * 把前端传的字符串 ID 转成 Long。
     *
     * <p>必须显式判：直接 {@code Long.parseLong} 抛的 NumberFormatException
     * 会被全局兜底成 50000，前端看到「服务内部错误」以为后端崩了，
     * 实际只是传错了个参数。
     */
    public static Long parseId(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, field + " 不能为空");
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, field + " 必须是数字");
        }
    }

    /**
     * 从模型返回的文本里解析分数。
     *
     * <p>宽容解析而不是强求 JSON：评估提示词是用户自己写的，
     * 有人让它返回 JSON，有人让它「直接给分再说明理由」。
     * 强求一种格式会让另一批人莫名其妙地拿不到分。
     *
     * <p>顺序：先找 {@code score} 字段的 JSON 形态，再退化为「第一个数字」。
     *
     * @return 分数（未裁剪，由调用方决定是否视为越界）
     * @throws IllegalArgumentException 文本里没有任何数字
     */
    public static BigDecimal parseScore(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("模型输出为空，无法解析分数");
        }
        // 先试 {"score": 85, ...} —— 这是提示词里最常见的格式
        Matcher jsonMatcher = Pattern
                .compile("\"score\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)", Pattern.CASE_INSENSITIVE)
                .matcher(text);
        if (jsonMatcher.find()) {
            return new BigDecimal(jsonMatcher.group(1));
        }
        // 再退化为第一个数字
        Matcher matcher = NUMBER.matcher(text);
        if (matcher.find()) {
            return new BigDecimal(matcher.group());
        }
        throw new IllegalArgumentException("模型输出里没有数字，无法解析分数");
    }

    /**
     * 从模型输出里取理由部分：去掉 JSON 结构后剩余的文本。
     *
     * <p>取不到就返回整段（截断），比丢掉更有用 —— 前端至少能看到模型说了什么。
     */
    public static String parseReason(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Matcher matcher = Pattern
                .compile("\"reason\"\\s*:\\s*\"([^\"]*)\"", Pattern.CASE_INSENSITIVE)
                .matcher(text);
        if (matcher.find()) {
            return truncate(matcher.group(1), 1000);
        }
        return truncate(text.trim(), 1000);
    }

    /** 按列宽截断，避免写库时报「value too long」 */
    public static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
