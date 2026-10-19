package com.minicoze.server.common.constant;

import java.util.regex.Pattern;

/**
 * 全链路 traceId 与内部鉴权常量。
 *
 * <p>traceId 为 32 位小写 hex，经 {@code X-Trace-Id} 全链路透传。
 * <b>生成权唯一归前端</b>；Java 只做格式校验 + 兜底生成，Python 与 B/C/F 只透传不生成。
 *
 * <p>⚠️ 头名只允许存在这一份常量。HTTP 头大小写不敏感，但代码里写两种拼法
 * 会让 grep、抓包和文档各说各话。
 *
 * <p>内部通道头名统一 {@code X-Service-Token}（2026-10-19 拍板），
 * 旧方案 {@code X-Agent-Token} 已废弃，他方仍发旧名一律 401。
 */
public final class TraceConstants {

    /** traceId 的 HTTP 头名，收发统一用这个。 */
    public static final String HEADER = "X-Trace-Id";

    /** MDC key，与 logback pattern 的 {@code %X{traceId}} 对应。 */
    public static final String MDC_KEY = "traceId";

    /** MDC key：用户维度，按需写入，本方案不强制。 */
    public static final String MDC_USER_KEY = "userId";

    /** Java↔Python 内部通道令牌头，须与 Python 侧完全一致，否则联调直接 401。 */
    public static final String SERVICE_TOKEN_HEADER = "X-Service-Token";

    /** 内部回调路径前缀（不含 context-path），只有本前缀下的请求参与内部鉴权。 */
    public static final String INTERNAL_PATH_PREFIX = "/internal/";

    /**
     * 唯一合法格式：32 位小写 hex。
     *
     * <p>⚠️ 本正则按<b>值域</b>校验，与 DB 列宽是两件事：核心 E 的
     * {@code agent_trace}/{@code message} 已是 {@code VARCHAR(32)}，但核心 B
     * {@code retrieve_trace}、核心 C {@code workflow_run}、核心 F
     * {@code plugin_invocation} 的文档仍写 {@code VARCHAR(64)}（跨模块待办 X3）。
     * X3 闭环前若 B/C/F 真发 64 位，本正则判非法 → Java 兜底重生成 →
     * <b>链路静默断链</b>，这是当前最大的隐性风险。
     */
    public static final Pattern HEX32 = Pattern.compile("^[0-9a-f]{32}$");

    /**
     * 超长脏值上限，参与校验（见 {@code TraceIdContext#normalize}）。
     * 响应头有长度上限，超长会直接业务失败，故视非法并兜底重生成。
     */
    public static final int MAX_LENGTH = 64;

    private TraceConstants() {
    }
}