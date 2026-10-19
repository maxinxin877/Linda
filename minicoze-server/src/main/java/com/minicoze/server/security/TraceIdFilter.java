package com.minicoze.server.security;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

import com.minicoze.server.common.constant.TraceConstants;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 服务端 traceId 入口过滤器（① 解析/兜底 + ② 写 MDC + ④ 响应头回写）。
 *
 * <p>⚠️ <b>绝不声明为 {@code @Component}</b>：Filter 类型的 Bean 会被Servlet 容器
 * 再自动注册一次，与 {@code FilterRegistrationBean} 叠加后<b>执行两遍</b> ——
 * 第一遍绑定的 traceId 被第二遍的 finally 清掉，表现为「日志里偶发没有 traceId」。
 * 注册见 {@code config.TraceWebConfig}（手动 new + 显式注册）。
 *
 * <p>⚠️ <b>必须覆盖 ASYNC 派发</b>：SSE（{@code SseEmitter}）走异步派发，
 * 默认 {@code OncePerRequestFilter} 会跳过，导致流结束时日志没有 traceId。
 *
 * <p><b>order = -100</b>（见注册处）：必须早于 {@code JwtAuthenticationFilter}，
 * 这样认证失败（401）时日志里也有 traceId。
 */
public class TraceIdFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(TraceIdFilter.class);

    /** ASYNC 派发也要跑（SSE 必须） */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    /** ERROR 派发也要跑（sendError / 容器错误页） */
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        // ① 读 Header → 校验（非法/缺失则兜底重生成）
        String traceId = TraceIdContext.resolve(request.getHeader(TraceConstants.HEADER));

        // ② 写 MDC（logback %X{traceId} 从此生效）+ ThreadLocal
        TraceIdContext.bind(traceId);

        // ④ 响应头回写：必须在 chain 之前 —— SSE 提前提交也带得上
        writeBackHeader(response, traceId);

        long startedAt = System.currentTimeMillis();
        try {
            filterChain.doFilter(request, response);
        } finally {
            // 兜底再写一次（后续有代码覆盖过 header 时仍能回传）
            writeBackHeader(response, traceId);

            // 访问日志：只在 REQUEST 派发打，避免 ASYNC 完成时重复一行
            if (!isAsyncDispatch(request)) {
                log.info("[trace] HTTP {} {} status={} cost={}ms async={} traceId={}",
                        request.getMethod(),
                        request.getRequestURI(),
                        response.getStatus(),
                        System.currentTimeMillis() - startedAt,
                        request.isAsyncStarted(),
                        traceId);
            } else {
                log.debug("[trace] ASYNC 完成 {} {} status={} traceId={}",
                        request.getMethod(), request.getRequestURI(), response.getStatus(), traceId);
            }

            // 无论同步还是异步都要清；异步线程的 MDC 由 TraceMdcTaskDecorator 单独复制
            TraceIdContext.clear();
        }
    }

    /**
     * 把 traceId 写进响应头。
     * <p>响应已提交时 {@code setHeader} 会被容器忽略（部分容器抛状态异常），
     * 这里显式判断 + 捕获，保证不影响业务返回。
     */
    private void writeBackHeader(HttpServletResponse response, String traceId) {
        if (response.isCommitted()) {
            return;
        }
        try {
            response.setHeader(TraceConstants.HEADER, traceId);
        } catch (IllegalStateException ex) {
            log.debug("[trace] 响应头回写失败（响应已提交）traceId={}", traceId);
        }
    }
}