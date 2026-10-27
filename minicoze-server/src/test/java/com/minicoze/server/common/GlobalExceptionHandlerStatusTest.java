package com.minicoze.server.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.exception.BusinessException;

/**
 * {@link GlobalExceptionHandler} 的 HTTP 状态码口径契约测试（E1）。
 *
 * <p>🔴 <b>这个测试补的是一个长期没被测的死角</b>：全项目原本<b>一条断言 HTTP 状态码的用例都没有</b>，
 * 于是「40300 在 Service 层返回 200、在 Security 层返回 403」这个不一致活了很久，
 * 直到写接口文档逐条对代码才发现。
 *
 * <p><b>本类钉死的口径</b>（E1，2026-10-27 拍板）：
 * <ul>
 *   <li>协议层：40100 → 401、40300 → 403，与 Filter / Security 层对齐；</li>
 *   <li>业务层：其余一律 <b>200</b> + {@code code != 0}；</li>
 *   <li>50000（未捕获异常）由另一个 handler 方法处理，返回 500，不在本类范围。</li>
 * </ul>
 */
@DisplayName("E1 口径：业务异常的 HTTP 状态码")
class GlobalExceptionHandlerStatusTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(objectMapper);

    /** 走一遍 handler，返回响应（含已写入的 body） */
    private MockHttpServletResponse invoke(BusinessException ex) throws IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.handleBusinessException(ex, response);
        return response;
    }

    // ============================================================
    // ① 协议层：必须用真状态码
    // ============================================================

    @Test
    @DisplayName("🔴 40100 → HTTP 401（与 RestAuthenticationEntryPoint / InternalAuthFilter 一致）")
    void unauthorizedUsesReal401() throws IOException {
        MockHttpServletResponse response = invoke(new BusinessException(ErrorCode.UNAUTHORIZED));

        assertEquals(401, response.getStatus(),
                "40100 是协议层错误，Service 层抛出的必须与 Filter 层一样是 401");
        assertTrue(response.getContentAsString(StandardCharsets.UTF_8).contains("\"code\":40100"),
                "body 仍须是统一结构，且 code 为 40100");
    }

    @Test
    @DisplayName("🔴 40300 → HTTP 403（否则同一个码在 Service 层是 200、在 Security 层是 403）")
    void forbiddenUsesReal403() throws IOException {
        MockHttpServletResponse response = invoke(new BusinessException(ErrorCode.FORBIDDEN));

        assertEquals(403, response.getStatus(),
                "40300 在 RestAccessDeniedHandler 里是真 403，Service 层抛的也必须是 403");
        assertTrue(response.getContentAsString(StandardCharsets.UTF_8).contains("\"code\":40300"));
    }

    // ============================================================
    // ② 业务层：必须 200（回归护栏，防止有人改成读 getHttpStatus()）
    // ============================================================

    @Test
    @DisplayName("🔴 40400 → 仍为 HTTP 200（它不是「路径不存在」，而是「资源不属于你」，做真 404 会让前端无法区分）")
    void notFoundStaysHttp200() throws IOException {
        MockHttpServletResponse response = invoke(new BusinessException(ErrorCode.NOT_FOUND));

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString(StandardCharsets.UTF_8).contains("\"code\":40400"));
    }

    @Test
    @DisplayName("🔴 40901 重复提交 → 仍为 HTTP 200（否则 SDK 的重试逻辑会误判成网络故障）")
    void duplicateSubmitStaysHttp200() throws IOException {
        assertEquals(200, invoke(new BusinessException(ErrorCode.DUPLICATE_SUBMIT)).getStatus());
    }

    @Test
    @DisplayName("🔴 40903 Agent 未发布 → 仍为 HTTP 200")
    void agentNotPublishedStaysHttp200() throws IOException {
        assertEquals(200, invoke(new BusinessException(ErrorCode.AGENT_NOT_PUBLISHED)).getStatus());
    }

    @Test
    @DisplayName("🔴 40401 模型配置不存在 → 仍为 HTTP 200")
    void modelConfigNotFoundStaysHttp200() throws IOException {
        assertEquals(200, invoke(new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND)).getStatus());
    }

    @Test
    @DisplayName("🔴 40000 参数校验 → 仍为 HTTP 200")
    void paramInvalidStaysHttp200() throws IOException {
        assertEquals(200, invoke(new BusinessException(ErrorCode.PARAM_INVALID)).getStatus());
    }

    // ============================================================
    // ③ 边界：customCode 构造器（errorCode == null）不能 NPE
    // ============================================================

    @Test
    @DisplayName("🔴 customCode 构造器（errorCode=null）→ 不 NPE，且按业务层返 200")
    void customCodeConstructorDoesNotThrow() throws IOException {
        // 核心 F 大量用这个构造器，例如 PluginServiceImpl 的 40400/40901/40000
        MockHttpServletResponse response = invoke(new BusinessException(40400, "该插件下工具不存在"));

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString(StandardCharsets.UTF_8).contains("\"code\":40400"),
                "自定义码要原样写入 body");
    }
}