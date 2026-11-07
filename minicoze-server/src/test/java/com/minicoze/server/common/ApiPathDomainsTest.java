package com.minicoze.server.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * 路由域判定的边界测试。
 *
 * 这个判定同时决定鉴权、限流、4xxxx 状态码三件事，写宽了会让 /v1/api-keys 被当成对外接口，
 * 写窄了会让 /v1/agents 落到 JWT 链被拦成 401。所以边界值单独钉死。
 */
@DisplayName("API Key 路由域判定")
class ApiPathDomainsTest {

    @Test
    @DisplayName("agents 域：子路径与根路径都算")
    void agentsPathsAreApiKeyDomain() {
        assertTrue(ApiPathDomains.isApiKeyDomain("/v1/agents"));
        assertTrue(ApiPathDomains.isApiKeyDomain("/v1/agents/2116150092622565378/run"));
        assertTrue(ApiPathDomains.isApiKeyDomain("/v1/agents/2116150092622565378/stream"));
    }

    @Test
    @DisplayName("usage 域：只认精确路径")
    void usagePathIsApiKeyDomain() {
        assertTrue(ApiPathDomains.isApiKeyDomain("/v1/usage"));
        assertFalse(ApiPathDomains.isApiKeyDomain("/v1/usage/detail"),
                "usage 未做子路由，带子路径说明是别的接口，不该被当对外面");
    }

    @Test
    @DisplayName("同前缀不同词根不算：/v1/agentsxxx 与 /v1/api-keys 都是 JWT 域")
    void lookalikePathsAreNotApiKeyDomain() {
        assertFalse(ApiPathDomains.isApiKeyDomain("/v1/agentsxxx/run"),
                "裸 startsWith 会把 agentsxxx 算进来，而 securityMatcher 不匹配它");
        assertFalse(ApiPathDomains.isApiKeyDomain("/v1/api-keys"),
                "管理接口走 JWT + 前端 unwrap，不能被抬成 400");
        assertFalse(ApiPathDomains.isApiKeyDomain("/v1/api-keys/12/rotate"));
        assertFalse(ApiPathDomains.isApiKeyDomain("/conversations"));
        assertFalse(ApiPathDomains.isApiKeyDomain("/v1"));
    }

    @Test
    @DisplayName("空值与 null 不抛异常")
    void nullAndEmptyAreSafe() {
        assertFalse(ApiPathDomains.isApiKeyDomain((String) null));
        assertFalse(ApiPathDomains.isApiKeyDomain(""));
        assertFalse(ApiPathDomains.isApiKeyDomain((jakarta.servlet.http.HttpServletRequest) null));
    }

    @Test
    @DisplayName("pathOf 优先用 getServletPath，它已剥离 context-path")
    void pathOfPrefersServletPath() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/agents/1/run");
        request.setContextPath("/api");
        request.setServletPath("/v1/agents/1/run");

        assertEquals("/v1/agents/1/run", ApiPathDomains.pathOf(request));
        assertTrue(ApiPathDomains.isApiKeyDomain(request));
    }

    @Test
    @DisplayName("servletPath 为空时退回 URI 剥 context-path，不带 /api")
    void pathOfStripsContextPathWhenServletPathEmpty() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/agents/1/run");
        request.setContextPath("/api");

        assertEquals("/v1/agents/1/run", ApiPathDomains.pathOf(request));
        assertTrue(ApiPathDomains.isApiKeyDomain(request),
                "带 context-path 的原始 URI 必须先剥掉 /api 才能判域");
    }

    @Test
    @DisplayName("context-path 为空时不误删路径")
    void pathOfHandlesEmptyContextPath() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/usage");
        request.setContextPath("");

        assertEquals("/v1/usage", ApiPathDomains.pathOf(request));
    }
}