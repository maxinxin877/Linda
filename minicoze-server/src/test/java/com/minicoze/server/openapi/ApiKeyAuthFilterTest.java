package com.minicoze.server.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.openapi.entity.ApiKey;
import com.minicoze.server.openapi.mapper.ApiKeyMapper;
import com.minicoze.server.openapi.util.ApiKeyUtil;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * API Key 鉴权过滤器的否定与正向用例。
 *
 * 三个失败分支必须分别断言，因为它们对外是不同的码：
 * 缺头与格式错都是 40100，查不到与已撤销统一是 40101（不泄露 Key 是否曾存在）。
 * 只有否定断言不够：必须配一条合法 Key 放行的正向对照，
 * 否则「全部拒绝」也能让否定用例通过。
 */
class ApiKeyAuthFilterTest {

    private static final String SALT = "unit-test-salt";

    private static final String VALID_SECRET = "sk-0123456789abcdef0123456789abcdef";

    private final ApiKeyMapper apiKeyMapper = mock(ApiKeyMapper.class);

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final ApiKeyAuthFilter filter =
            new ApiKeyAuthFilter(apiKeyMapper, new ApiKeyUtil(SALT), objectMapper);

    @AfterEach
    void clearContext() {
        // 过滤器自己会清，这里兜底，避免用例之间串身份
        ApiKeyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void missingAuthorizationHeaderIsRejectedAs40100() throws Exception {
        MockHttpServletResponse response = doFilter(null);

        assertEquals(401, response.getStatus());
        assertEquals(40100, bodyCode(response));
    }

    @Test
    void headerWithoutBearerPrefixIsRejectedAs40100() throws Exception {
        MockHttpServletResponse response = doFilter("Token " + VALID_SECRET);

        assertEquals(401, response.getStatus());
        assertEquals(40100, bodyCode(response));
    }

    @Test
    void malformedSecretIsRejectedAs40100() throws Exception {
        // 少了 sk- 前缀，属于格式问题，还没到查库那一步
        MockHttpServletResponse response = doFilter("Bearer " + "0123456789abcdef0123456789abcdef");

        assertEquals(401, response.getStatus());
        assertEquals(40100, bodyCode(response));
    }

    @Test
    void unknownSecretIsRejectedAs40101() throws Exception {
        when(apiKeyMapper.selectOne(any())).thenReturn(null);

        MockHttpServletResponse response = doFilter("Bearer " + VALID_SECRET);

        assertEquals(401, response.getStatus());
        assertEquals(40101, bodyCode(response));
    }

    @Test
    void revokedSecretIsRejectedAs40101() throws Exception {
        ApiKey revoked = activeKey();
        revoked.setStatus("revoked");
        when(apiKeyMapper.selectOne(any())).thenReturn(revoked);

        MockHttpServletResponse response = doFilter("Bearer " + VALID_SECRET);

        assertEquals(401, response.getStatus());
        assertEquals(40101, bodyCode(response));
    }

    @Test
    void validKeyPassesAndBindsUserId() throws Exception {
        when(apiKeyMapper.selectOne(any())).thenReturn(activeKey());

        AtomicBoolean chainCalled = new AtomicBoolean(false);
        AtomicReference<Long> boundUserId = new AtomicReference<>();
        MockHttpServletRequest request = request("Bearer " + VALID_SECRET);
        MockHttpServletResponse response = new MockHttpServletResponse();

        // 在链里读上下文：过滤器退出时一定会 clear，不能在外面读
        FilterChain chain = (req, res) -> {
            chainCalled.set(true);
            boundUserId.set(ApiKeyContext.currentUserId());
        };
        filter.doFilter(request, response, chain);

        assertTrue(chainCalled.get(), "合法 Key 必须放行到后续链");
        assertNotNull(boundUserId.get(), "放行时必须把 userId 写入 ApiKeyContext");
        assertEquals(42L, boundUserId.get());
        assertFalse(response.isCommitted());
    }

    private MockHttpServletResponse doFilter(String authorization) throws Exception {
        MockHttpServletRequest request = request(authorization);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = (req, res) -> {
            throw new AssertionError("不该放行到后续链");
        };
        filter.doFilter(request, response, chain);
        return response;
    }

    /**
     * 路径不含 context-path：/api 由容器剥离，过滤器里看到的是 /v1/...
     */
    private MockHttpServletRequest request(String authorization) {
        MockHttpServletRequest request =
                new MockHttpServletRequest("POST", "/api/v1/agents/1/run");
        request.setContextPath("/api");
        request.setRequestURI("/api/v1/agents/1/run");
        if (authorization != null) {
            request.addHeader(HttpHeaders.AUTHORIZATION, authorization);
        }
        return request;
    }

    private int bodyCode(MockHttpServletResponse response) throws Exception {
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        JsonNode node = objectMapper.readTree(body);
        return node.path("code").asInt();
    }

    private ApiKey activeKey() {
        ApiKey key = new ApiKey();
        key.setId(7L);
        key.setUserId(42L);
        key.setKeyPrefix("sk-01");
        key.setKeyHash("hash");
        key.setStatus("active");
        key.setQpsLimit(10);
        key.setDailyLimit(1000);
        // 刚用过：跳过 update last_used_at 的写库
        key.setLastUsedAt(LocalDateTime.now());
        return key;
    }
}
