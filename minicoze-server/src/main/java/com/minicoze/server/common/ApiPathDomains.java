package com.minicoze.server.common;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 路由域判定。
 *
 * API Key 域是对外开放面（AgentRunController 与用量接口），JWT 域是管理页与内部接口。
 * 这条边界同时决定三件事：谁来做鉴权、谁来限流、4xxxx 业务码是否要落成真实 4xx 状态码。
 * 三处必须共用同一份判定：任何一处单独改都会让两侧口径错位，
 * 例如鉴权放行了、限流却按内部接口跳过，或内部接口被改成 400 把前端 unwrap 打穿。
 *
 * 路径口径统一为「requestURI 去掉 context-path」，即 /v1/agents/1/run 而不是 /api/v1/...
 * （context-path 已经是 /api，用 getServletPath 在异步派发里还可能是转发后的路径）。
 */
public final class ApiPathDomains {

    private static final String API_KEY_AGENTS = "/v1/agents";

    private static final String API_KEY_USAGE = "/v1/usage";

    /**
     * 给 Spring Security matcher 用的 Ant 通配形式。
     * securityMatcher 匹配的是去掉 context-path 的路径，与 isApiKeyDomain 同一口径。
     */
    public static final String[] API_KEY_ANT_PATTERNS = {API_KEY_AGENTS + "/**", API_KEY_USAGE};

    private ApiPathDomains() {
    }

    /**
     * 请求是否落在 API Key 域。
     */
    public static boolean isApiKeyDomain(HttpServletRequest request) {
        return request != null && isApiKeyDomain(pathOf(request));
    }

    /**
     * 路径是否落在 API Key 域，path 需已去掉 context-path。
     *
     * 边界写成「等于 /v1/agents 或以 /v1/agents/ 开头」，不用裸 startsWith("/v1/agents")：
     * 后者会把 /v1/agentsxxx 也算进这个域，而 securityMatcher 的 /v1/agents/** 并不匹配它，
     * 于是过滤器认为该管、安全链却把它交给 JWT 域，出现「一半拦一半不拦」。
     */
    public static boolean isApiKeyDomain(String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        if (API_KEY_USAGE.equals(path)) {
            return true;
        }
        return path.equals(API_KEY_AGENTS) || path.startsWith(API_KEY_AGENTS + "/");
    }

    /**
     * 取去掉 context-path 后的路径，供各过滤器与异常处理器共用，避免三处各写一遍 substring。
     *
     * 优先 getServletPath()：它已剥离 context-path 且是解码后的路径，不会因为路径里有
     * 编码字符而判错域。异步派发与 MockMvc 场景下它可能为空，此时退回 URI 剥 context-path，
     * 两条路径得到的都是 /v1/agents/1/run 这种形式。
     */
    public static String pathOf(HttpServletRequest request) {
        String servletPath = request.getServletPath();
        if (servletPath != null && !servletPath.isEmpty()) {
            return servletPath;
        }
        String uri = request.getRequestURI();
        if (uri == null) {
            return "";
        }
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }
}