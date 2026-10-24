package com.minicoze.server.common.constant;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

 /**
 * 时间出参统一格式化。
 *
 * 为什么出参要补 +08:00 偏移：DB 的 TIMESTAMP 没有时区信息，
 * 直接序列化成 "2026-10-19T12:00:00" 前端无法判断是哪个时区的时间。
 * 补上偏移后前端不再做时区转换，直接展示即可。
 *
 * 🔴 不要用 @JsonFormat 逐字段标：出参点有十几个，
 * 漏一处就会出现「有的带偏移有的不带」，前端排序会错乱。统一走本工具。
 */
public final class LocalTimeUtils {

    /** 出参格式：ISO-8601 带偏移，不带毫秒 */
    private static final DateTimeFormatter OUT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private LocalTimeUtils() {
    }

    /** 出参：补 +08:00 偏移；null 安全（返回 null，序列化成 JSON null） */
    public static String format(LocalDateTime t) {
        return t == null ? null : OUT.format(t.atZone(ZONE));
    }
}
