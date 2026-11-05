package com.minicoze.server.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.exception.BusinessException;

/**
 * GlobalExceptionHandler 的 HTTP 状态码契约测试。
 * 以前全项目一条断言状态码的用例都没有，于是「40300 在 Service 层返 200、Security 层返 403」
 * 这个不一致活了很久，直到写接口文档逐条对代码才发现。
 * 钉死的口径：401xx→401、403xx→403、404xx→404、409xx→409、5xxxx→500/502/504，
 * 400xx 与 440xx 段**在内部接口**仍是 200，customCode 构造器要按码值反查，同码必须同态。
 * 50000（未捕获异常）由另一个 handler 处理，不在本类范围。
 *
 * 唯一的域差异：同样的 4xxxx 落在 API Key 域（/v1/agents/**）必须抬成 400，
 * 对外契约不能让网关与监控把参数错误统计成成功，见 paramErrorStatus。
 */
@DisplayName("业务异常的 HTTP 状态码")
class GlobalExceptionHandlerStatusTest {

    /** 内部接口路径：JWT 域，4xxxx 维持 200 */
    private static final String INTERNAL_PATH = "/conversations";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(objectMapper);

    /** 走一遍 handler（内部接口路径），返回含 body 的响应 */
    private MockHttpServletResponse invoke(BusinessException ex) throws IOException {
        return invokeOn(ex, INTERNAL_PATH);
    }

    /** 指定请求路径走一遍 handler：用于验证 API Key 域的状态码抬升 */
    private MockHttpServletResponse invokeOn(BusinessException ex, String path) throws IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api" + path);
        request.setContextPath("/api");
        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.handleBusinessException(ex, request, response);
        return response;
    }

    @Test
    @DisplayName("40100 → 401，与 RestAuthenticationEntryPoint / InternalAuthFilter 一致")
    void unauthorizedUsesReal401() throws IOException {
        MockHttpServletResponse response = invoke(new BusinessException(ErrorCode.UNAUTHORIZED));

        assertEquals(401, response.getStatus(),
                "Service 层抛的必须与 Filter 层一样是 401");
        assertTrue(response.getContentAsString(StandardCharsets.UTF_8).contains("\"code\":40100"),
                "body 仍是统一结构，code 原样保留");
    }

    @Test
    @DisplayName("40300 → 403，否则同码在 Service 层 200、Security 层 403")
    void forbiddenUsesReal403() throws IOException {
        MockHttpServletResponse response = invoke(new BusinessException(ErrorCode.FORBIDDEN));

        assertEquals(403, response.getStatus());
        assertTrue(response.getContentAsString(StandardCharsets.UTF_8).contains("\"code\":40300"));
    }

    @Test
    @DisplayName("40400 → 404")
    void notFoundUsesReal404() throws IOException {
        MockHttpServletResponse response = invoke(new BusinessException(ErrorCode.NOT_FOUND));

        assertEquals(404, response.getStatus());
        assertTrue(response.getContentAsString(StandardCharsets.UTF_8).contains("\"code\":40400"),
                "body 仍是统一结构，业务码原样保留");
    }

    @Test
    @DisplayName("40401 模型配置不存在 → 404")
    void modelConfigNotFoundUsesReal404() throws IOException {
        assertEquals(404, invoke(new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND)).getStatus());
    }

    @Test
    @DisplayName("40901 重复提交 → 409")
    void duplicateSubmitUsesReal409() throws IOException {
        assertEquals(409, invoke(new BusinessException(ErrorCode.DUPLICATE_SUBMIT)).getStatus());
    }

    @Test
    @DisplayName("40903 Agent 未发布 → 409")
    void agentNotPublishedUsesReal409() throws IOException {
        assertEquals(409, invoke(new BusinessException(ErrorCode.AGENT_NOT_PUBLISHED)).getStatus());
    }

    @Test
    @DisplayName("40000 参数校验 → 200")
    void paramInvalidStaysHttp200() throws IOException {
        assertEquals(200, invoke(new BusinessException(ErrorCode.PARAM_INVALID)).getStatus());
    }

    @Test
    @DisplayName("44001 知识库不存在 → 200，440xx 段本就标 200")
    void knowledgeBaseNotFoundStaysHttp200() throws IOException {
        assertEquals(200, invoke(new BusinessException(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND)).getStatus());
    }

    @Test
    @DisplayName("customCode=40400 → 404，与枚举构造器同码同态")
    void customCodeResolvesSameStatusAsEnum() throws IOException {
        MockHttpServletResponse response = invoke(new BusinessException(40400, "该插件下工具不存在"));

        assertEquals(404, response.getStatus(),
                "40400 用哪个构造器状态码都必须一致");
        assertTrue(response.getContentAsString(StandardCharsets.UTF_8).contains("\"code\":40400"));
    }

    @Test
    @DisplayName("customCode 为未登记码 → 兜底 200，不抛异常")
    void unregisteredCustomCodeFallsBackTo200() throws IOException {
        MockHttpServletResponse response = invoke(new BusinessException(49999, "未登记的自定义码"));

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString(StandardCharsets.UTF_8).contains("\"code\":49999"));
    }

    @Test
    @DisplayName("遍历全部 ErrorCode：响应状态必须等于声明的 httpStatus")
    void everyErrorCodeMatchesItsDeclaredHttpStatus() throws IOException {
        for (ErrorCode code : ErrorCode.values()) {
            if (code == ErrorCode.OK) {
                continue;
            }
            MockHttpServletResponse response = invoke(new BusinessException(code));
            assertEquals(code.getHttpStatus(), response.getStatus(),
                    "ErrorCode." + code.name() + " 声明 " + code.getHttpStatus()
                            + "，实际 " + response.getStatus());
        }
    }

    @Test
    @DisplayName("遍历全部 ErrorCode：int 构造与枚举构造结果必须一致")
    void everyErrorCodeIsResolvableFromCustomCode() throws IOException {
        for (ErrorCode code : ErrorCode.values()) {
            if (code == ErrorCode.OK) {
                continue;
            }
            MockHttpServletResponse fromEnum = invoke(new BusinessException(code));
            MockHttpServletResponse fromInt = invoke(new BusinessException(code.getCode(), "x"));
            assertEquals(fromEnum.getStatus(), fromInt.getStatus(),
                    "ErrorCode." + code.name() + " 用 int 构造时状态不一致，fromCode 反查失效");
        }
    }

    @Test
    @DisplayName("40000 落在 API Key 域（/v1/agents/**）→ 400，body 业务码不变")
    void paramInvalidOnApiKeyDomainUsesReal400() throws IOException {
        MockHttpServletResponse response =
                invokeOn(new BusinessException(ErrorCode.PARAM_INVALID, "agentId 必须是数字"),
                        "/v1/agents/abc/run");

        assertEquals(400, response.getStatus(),
                "对外 API 参数错误必须是 4xx：网关与监控只看状态码，200 会把失败统计成成功");
        assertTrue(response.getContentAsString(StandardCharsets.UTF_8).contains("\"code\":40000"),
                "body 结构不变，调用方仍可判 body.code");
    }

    @Test
    @DisplayName("40000 落在 /v1/api-keys（JWT 域）→ 仍是 200，不能误伤管理页")
    void paramInvalidOnJwtDomainStaysHttp200() throws IOException {
        MockHttpServletResponse response =
                invokeOn(new BusinessException(ErrorCode.PARAM_INVALID, "name 过长"), "/v1/api-keys");

        assertEquals(200, response.getStatus(),
                "/v1/api-keys 走前端 unwrap，改成 400 会让 instanceof ApiError 的分支全部失效");
    }

    @Test
    @DisplayName("5xxxx 落在 API Key 域不被抬成 400，枚举声明的 502 优先")
    void serverErrorOnApiKeyDomainKeepsRealStatus() throws IOException {
        assertEquals(502, invokeOn(new BusinessException(ErrorCode.UPSTREAM_ERROR), "/v1/agents/1/run").getStatus());
        assertEquals(504, invokeOn(new BusinessException(ErrorCode.AGENT_TIMEOUT), "/v1/agents/1/run").getStatus());
    }
}