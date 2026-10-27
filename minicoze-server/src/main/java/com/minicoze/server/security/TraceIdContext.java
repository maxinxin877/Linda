package com.minicoze.server.security;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import com.minicoze.server.common.constant.TraceConstants;

/**
 * 请求级 traceId 上下文（ThreadLocal + MDC 双写）。
 *
 * <p>双写原因：MDC 供 logback {@code %X{traceId}} 消费，ThreadLocal 供业务代码直接读。
 *
 * <p>⚠️ <b>必须在 finally 里 {@link #clear()}</b>：Tomcat 线程池复用线程，不清理会把上一个请求的
 * traceId 泄漏给下一个不相干请求，表现为「A 用户日志里出现 B 用户 traceId」——最难查的一类污染。
 *
 * <p>⚠️ <b>跨线程必须显式传递</b>：ThreadLocal / MDC 都不会自动跨线程。两条路——
 * 线程池任务走 {@code TraceMdcTaskDecorator}（只装饰 {@code traceExecutor}，
 * 直接 {@code CompletableFuture.supplyAsync(...)} 会丢）；
 * Reactor 回调走「提交线程取快照 + 回调内 bind + finally 还原」，
 * 见 {@code PythonAgentClientServiceImpl#withTrace}。新增第三方线程入口时，
 * 这两套覆盖不到，必须自己搬。
 *
 * @see com.minicoze.server.config.TraceExecutorConfig
 */
public final class TraceIdContext {

    private static final Logger log = LoggerFactory.getLogger(TraceIdContext.class);

    private static final ThreadLocal<String> HOLDER = new ThreadLocal<>();

    private TraceIdContext() {
    }

    /**
     * 规范化上游传来的 traceId。
     *
     * @return 合法时返回 32 位小写 hex；非法时返回 {@code null}
     */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        // 超长脏值直接判非法：不进正则，避免在超长字符串上做匹配
        if (trimmed.length() > TraceConstants.MAX_LENGTH) {
            return null;
        }
        return TraceConstants.HEX32.matcher(trimmed).matches() ? trimmed : null;
    }

    /**
     * 解析上游 traceId：合法则沿用，缺失或非法则兜底生成。
     *
     * <p><b>日志级别</b>（待确认 Q4）：缺失 → DEBUG，因 S1 尚未接入、当前这条路径是唯一正常来源，
     * 用 WARN 会每请求刷噪声；非法 → WARN，意味着上游有 bug 或在伪造，必须留痕。
     * 若前端先于服务端合入 S1，「缺失」也该升为 WARN。
     *
     * @return 一定非空（32 位小写 hex）
     */
    public static String resolve(String raw) {
        String normalized = normalize(raw);
        if (normalized != null) {
            return normalized;
        }
        String generated = newTraceId();
        if (raw == null || raw.isBlank()) {
            log.debug("[trace] 上游未携带 traceId，Java 兜底生成：{}", generated);
        } else {
            log.warn("[trace] 上游 traceId 非法，已兜底重生成。raw={}", abbreviate(raw));
        }
        return generated;
    }

    /** 生成 32 位小写 hex（UUID 去掉横线） */
    public static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /** 绑定到当前线程（ThreadLocal + MDC），会覆盖已有值 */
    public static void bind(String traceId) {
        HOLDER.set(traceId);
        MDC.put(TraceConstants.MDC_KEY, traceId);
    }

    /**
     * 读取当前线程的 traceId。
     *
     * @return 请求线程内返回 32 位 hex；<b>非请求线程返回 {@code null}</b>（不兜底生成，
     *         避免把无关线程错误关联到某个用户请求上）
     */
    public static String get() {
        return HOLDER.get();
    }

    /** 清理当前线程的 traceId（必须在 finally 里调用） */
    public static void clear() {
        HOLDER.remove();
        MDC.remove(TraceConstants.MDC_KEY);
    }

    /** 日志用：把过长/含换行的脏值缩略，防止日志注入与刷屏 */
    private static String abbreviate(String raw) {
        String flat = raw.replaceAll("[\\r\\n\\t]", "_");
        return flat.length() <= 80 ? flat : flat.substring(0, 80) + "...";
    }
}