package com.minicoze.server.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.constant.TraceConstants;
import com.minicoze.server.config.InternalTokenProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.PrintWriter;
import java.io.StringWriter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/**
 * {@link InternalAuthFilter} 的路径判定回归测试。
 *
 * <p>🔴 <b>这个测试是被一个真实漏洞逼出来的</b>：原实现用
 * {@code getRequestURI().startsWith("/internal/")} 判定内部路径，
 * 而本项目 {@code context-path=/api}，{@code getRequestURI()} 返回的是
 * {@code /api/internal/...} —— 判定<b>永远为 false</b>，
 * 于是内部令牌校验被整段跳过，{@code /internal/**} 对全网敞开。
 * 实测：无 token 与错误 token 均成功拿到反查出的 userId。
 *
 * <p>这类缺陷单靠 code review 极难发现（代码看起来完全合理，
 * 注释还言之凿凿地说「context-path 已从 getRequestURI 中剥离」——那是错的），
 * 所以必须用测试把「context-path 存在时仍能识别内部路径」钉死。
 */
@DisplayName("内部通道鉴权：路径判定")
class InternalAuthFilterTest {

    private static final String TOKEN = "correct-token";

    private final InternalTokenProperties properties = new InternalTokenProperties();
    private final InternalAuthFilter filter =
            new InternalAuthFilter(properties, new ObjectMapper());

    @Test
    @DisplayName("🔴 context-path=/api 时，/api/internal/** 必须被识别为内部路径并要求令牌")
    void internalPath_detectedDespiteContextPath() throws Exception {
        properties.setToken(TOKEN);
        HttpServletRequest request = mockRequest("/api/internal/knowledge/retrieve", "/api");
        HttpServletResponse response = mockResponse();
        FilterChain chain = Mockito.mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        // 无令牌 → 必须写 401，且绝不放行到业务链
        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    @DisplayName("🔴 伪造 context-path 试图绕过：/internal/x 也必须被拦")
    void bareInternalPath_alsoProtected() throws Exception {
        properties.setToken(TOKEN);
        // 某些容器/代理下 getServletPath 可能为空，此时靠 URI 去 contextPath 的兜底分支
        HttpServletRequest request = mockRequest("/api/internal/x", "/api");
        Mockito.when(request.getServletPath()).thenReturn("");
        HttpServletResponse response = mockResponse();
        FilterChain chain = Mockito.mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    @DisplayName("令牌正确 → 放行到业务链")
    void validToken_passesThrough() throws Exception {
        properties.setToken(TOKEN);
        HttpServletRequest request = mockRequest("/api/internal/knowledge/retrieve", "/api");
        Mockito.when(request.getHeader(TraceConstants.SERVICE_TOKEN_HEADER)).thenReturn(TOKEN);
        HttpServletResponse response = mockResponse();
        FilterChain chain = Mockito.mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain, times(1)).doFilter(request, response);
    }

    @Test
    @DisplayName("对外路径不受内部令牌影响（/api/health 无 token 也放行）")
    void externalPath_notAffected() throws Exception {
        properties.setToken(TOKEN);
        HttpServletRequest request = mockRequest("/api/health", "/api");
        HttpServletResponse response = mockResponse();
        FilterChain chain = Mockito.mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain, times(1)).doFilter(request, response);
        verify(response, never()).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }

    @Test
    @DisplayName("🔴 令牌未配置时一律拒绝（绝不放行）")
    void unconfiguredToken_neverPasses() throws Exception {
        properties.setToken("");   // 模拟 AGENT_INTERNAL_TOKEN 缺失
        HttpServletRequest request = mockRequest("/api/internal/x", "/api");
        Mockito.when(request.getHeader(TraceConstants.SERVICE_TOKEN_HEADER)).thenReturn("");
        HttpServletResponse response = mockResponse();
        FilterChain chain = Mockito.mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    @DisplayName("相似前缀不算内部路径（/internal-legacy/x、/api/internalx）")
    void similarPrefix_notTreatedAsInternal() throws Exception {
        properties.setToken(TOKEN);
        for (String uri : new String[]{"/api/internal-legacy/x", "/api/internalx", "/api/x/internal/"}) {
            HttpServletRequest request = mockRequest(uri, "/api");
            HttpServletResponse response = Mockito.mock(HttpServletResponse.class);
            FilterChain chain = Mockito.mock(FilterChain.class);

            filter.doFilter(request, response, chain);

            // 不属于内部路径 → 不校验令牌，直接放行（与「内部路径被拒」的表现正好相反）
            verify(chain, times(1)).doFilter(request, response);
            verify(response, never()).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        }
    }

    private HttpServletRequest mockRequest(String uri, String contextPath) {
        HttpServletRequest request = Mockito.mock(HttpServletRequest.class);
        Mockito.when(request.getRequestURI()).thenReturn(uri);
        Mockito.when(request.getContextPath()).thenReturn(contextPath);
        // 默认 servletPath 正常：剥掉 context-path
        Mockito.when(request.getServletPath())
                .thenReturn(uri.startsWith(contextPath) ? uri.substring(contextPath.length()) : uri);
        return request;
    }

    /** 401 分支会真的写 body，所以 getWriter() 必须返回真实 PrintWriter 而非 null */
    private HttpServletResponse mockResponse() throws Exception {
        HttpServletResponse response = Mockito.mock(HttpServletResponse.class);
        Mockito.when(response.isCommitted()).thenReturn(false);
        Mockito.when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));
        return response;
    }
}
