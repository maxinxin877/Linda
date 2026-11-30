package com.minicoze.server.plugin.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.agent.mapper.AgentMapper;
import com.minicoze.server.modelmanagement.service.ApiKeyCryptoService;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.plugin.dto.CreatePluginRequestDTO;
import com.minicoze.server.plugin.entity.PluginInvocationEntity;
import com.minicoze.server.plugin.entity.PluginToolEntity;
import com.minicoze.server.plugin.mapper.PluginInvocationMapper;
import com.minicoze.server.plugin.mapper.PluginMapper;
import com.minicoze.server.plugin.mapper.PluginToolMapper;
import com.minicoze.server.plugin.service.impl.PluginServiceImpl;
import com.minicoze.server.plugin.support.PluginRateLimiter;
import com.minicoze.server.plugin.vo.ToolInvokeVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 插件模块的常驻契约回归。
 *
 * <p>这些用例来自二期手工验证过的场景（Apifox / curl 跑过一遍的那些），
 * 把它们固化成每次 mvn test 都会跑的一组，目的是「改插件代码时不用再手工点一遍」。
 *
 * <p>分四组：入参校验、执行与流水、来源归因、截断与限流。
 * 每条只断言一个契约点，失败时 DisplayName 直接说明坏的是哪条约定。
 */
@ExtendWith(MockitoExtension.class)
class PluginContractRegressionTest {

    private static final long PLUGIN_ID = 2000000000000000005L;
    private static final long TOOL_ID = 2100000000000000006L;
    private static final String TOOL_CODE = "calculator";

    @Mock
    private ApiKeyCryptoService apiKeyCryptoService;

    @Mock
    private PluginMapper pluginMapper;
    @Mock
    private PluginToolMapper toolMapper;
    @Mock
    private PluginInvocationMapper invocationMapper;
    @Mock
    private AgentMapper agentMapper;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private PluginServiceImpl service;
    private PluginToolEntity tool;

    @BeforeEach
    void setUp() throws Exception {
        service = new PluginServiceImpl(pluginMapper, toolMapper, invocationMapper, agentMapper,
                objectMapper, new PluginRateLimiter(true, 60, 60_000),
                apiKeyCryptoService);
        setField("pluginMaxAttempts", 2);
        setField("pluginRetryBackoffMs", 1L);
        setField("aiBaseUrl", "http://ai-service:8000");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("1001", null, List.of()));

        tool = new PluginToolEntity();
        tool.setId(TOOL_ID);
        tool.setPluginId(PLUGIN_ID);
        tool.setCode(TOOL_CODE);
        tool.setStatus("active");
        tool.setParameters(objectMapper.readTree("""
                {"type":"object","properties":{
                  "city":{"type":"string"},
                  "mode":{"type":"string","enum":["fast","slow"]}
                },"required":["city"]}"""));
    }

    private void setField(String name, Object value) throws Exception {
        Field field = PluginServiceImpl.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(service, value);
    }

    private void stubTool() {
        when(toolMapper.selectOne(any())).thenReturn(tool);
    }

    private void stubPython(Object response) {
        RestTemplate restTemplate = mock(RestTemplate.class);
        if (response instanceof RuntimeException failure) {
            when(restTemplate.postForObject(anyString(), any(), eq(Map.class))).thenThrow(failure);
        } else {
            when(restTemplate.postForObject(anyString(), any(), eq(Map.class))).thenReturn((Map) response);
        }
        setFieldQuietly("restTemplate", restTemplate);
    }

    private RestTemplate stubPythonSequence(Object first, Object second) {
        RestTemplate restTemplate = mock(RestTemplate.class);
        when(restTemplate.postForObject(anyString(), any(), eq(Map.class)))
                .thenThrow((RuntimeException) first)
                .thenReturn((Map) second);
        setFieldQuietly("restTemplate", restTemplate);
        return restTemplate;
    }

    private void setFieldQuietly(String name, Object value) {
        try {
            setField(name, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, Object> okResponse(Object data) {
        Map<String, Object> response = new HashMap<>();
        response.put("success", true);
        response.put("data", data);
        return response;
    }

    private JsonNode args(String json) throws Exception {
        return objectMapper.readTree(json);
    }

    private ToolInvokeVO invoke(JsonNode args) {
        return service.invokeTool(String.valueOf(PLUGIN_ID), TOOL_CODE, args, "trace-1", "call-1", null);
    }

    private PluginInvocationEntity writtenInvocation() {
        ArgumentCaptor<PluginInvocationEntity> captor = ArgumentCaptor.forClass(PluginInvocationEntity.class);
        verify(invocationMapper, times(1)).insert(captor.capture());
        return captor.getValue();
    }

    // ---------- 一、入参校验 ----------

    @Test
    @DisplayName("缺必填参数时直接拒绝，且不把请求发到 Python")
    void rejectsMissingRequiredArgument() throws Exception {
        stubTool();
        RestTemplate restTemplate = mock(RestTemplate.class);
        setFieldQuietly("restTemplate", restTemplate);

        assertThatThrownBy(() -> invoke(args("{\"mode\":\"fast\"}")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("缺少必填参数: city")
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.PARAM_INVALID.getCode()));
        verify(restTemplate, times(0)).postForObject(anyString(), any(), eq(Map.class));
    }

    @Test
    @DisplayName("类型不符时提示期望类型与实际类型")
    void rejectsWrongArgumentType() throws Exception {
        stubTool();

        assertThatThrownBy(() -> invoke(args("{\"city\":123}")))
                .hasMessageContaining("参数 city 类型不合法")
                .hasMessageContaining("string");
    }

    @Test
    @DisplayName("枚举外取值被拒，并列出可选值")
    void rejectsValueOutsideEnum() throws Exception {
        stubTool();

        assertThatThrownBy(() -> invoke(args("{\"city\":\"杭州\",\"mode\":\"turbo\"}")))
                .hasMessageContaining("取值不在允许范围内")
                .hasMessageContaining("fast");
    }

    @Test
    @DisplayName("schema 未声明的字段放行：模型常会多塞参数，不能因此让工具不可用")
    void ignoresUndeclaredArguments() throws Exception {
        stubTool();
        stubPython(okResponse("4"));

        ToolInvokeVO vo = invoke(args("{\"city\":\"杭州\",\"llm_extra\":\"x\",\"nested\":{\"a\":1}}"));

        assertThat(vo.success()).isTrue();
    }

    @Test
    @DisplayName("工具没有声明 parameters 时跳过校验，任何入参都放行")
    void skipsValidationWhenSchemaMissing() throws Exception {
        tool.setParameters(null);
        stubTool();
        stubPython(okResponse("4"));

        assertThat(invoke(args("{\"whatever\":[1,2,3]}")).success()).isTrue();
    }

    @Test
    @DisplayName("可选字段不传照常执行")
    void allowsOptionalArgumentOmitted() throws Exception {
        stubTool();
        stubPython(okResponse("4"));

        assertThat(invoke(args("{\"city\":\"杭州\"}")).success()).isTrue();
    }

    @Test
    @DisplayName("pluginId 不是数字时报参数错误，而不是当成未知插件")
    void rejectsMalformedPluginId() throws Exception {
        assertThatThrownBy(() -> service.invokeTool("abc", TOOL_CODE, args("{}"), "t", "c", null))
                .hasMessageContaining("pluginId 格式非法");
    }

    // ---------- 二、执行与流水 ----------

    @Test
    @DisplayName("调用成功时流水记 success，并带有耗时与输出摘要")
    void recordsSuccessInvocation() throws Exception {
        stubTool();
        stubPython(okResponse("4"));

        ToolInvokeVO vo = invoke(args("{\"city\":\"杭州\"}"));

        assertThat(vo.success()).isTrue();
        assertThat(vo.durationMs()).isNotNull();
        // 流水实体是同一个对象被就地改状态，insert 捕获到的必然是终态，
        // 因此只断言 updateById 落库的那一份
        ArgumentCaptor<PluginInvocationEntity> captor = ArgumentCaptor.forClass(PluginInvocationEntity.class);
        verify(invocationMapper).updateById(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("success");
        assertThat(captor.getValue().getOutputSummary()).isNotNull();
    }

    @Test
    @DisplayName("工具返回 success=false 时流水记 failed：HTTP 回来了不等于工具成功")
    void marksFailedWhenToolReportsFailure() throws Exception {
        stubTool();
        Map<String, Object> failed = new HashMap<>();
        failed.put("success", false);
        failed.put("error", "除数为零");
        stubPython(failed);

        ToolInvokeVO vo = invoke(args("{\"city\":\"杭州\"}"));

        assertThat(vo.success()).isFalse();
        ArgumentCaptor<PluginInvocationEntity> captor = ArgumentCaptor.forClass(PluginInvocationEntity.class);
        verify(invocationMapper).updateById(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("failed");
        assertThat(captor.getValue().getErrorSummary()).contains("除数为零");
    }

    @Test
    @DisplayName("该插件下没有这个工具时抛 40400，流水仍留一条 failed 便于排障")
    void rejectsUnknownTool() throws Exception {
        when(toolMapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> invoke(args("{\"city\":\"杭州\"}")))
                .hasMessageContaining("该插件下工具不存在")
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.NOT_FOUND.getCode()));
        ArgumentCaptor<PluginInvocationEntity> captor = ArgumentCaptor.forClass(PluginInvocationEntity.class);
        verify(invocationMapper).updateById(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("failed");
    }

    @Test
    @DisplayName("带了别人的 agentId 时在写流水之前就拒绝，不留脏流水")
    void rejectsForeignAgentBeforeWritingInvocation() throws Exception {
        // mock 默认返回 null，即「agent 不存在」，无需额外打桩
        assertThatThrownBy(() -> service.invokeTool(String.valueOf(PLUGIN_ID), TOOL_CODE,
                args("{}"), "t", "c", "5001"))
                .isInstanceOf(BusinessException.class);
        verify(invocationMapper, times(0)).insert(any(PluginInvocationEntity.class));
    }

    @Test
    @DisplayName("Python 连不上时不抛异常给调用方，返回 success=false 并说明原因")
    void returnsFailureWhenPythonUnreachable() throws Exception {
        stubTool();
        stubPython(new ResourceAccessException("connection reset"));

        ToolInvokeVO vo = invoke(args("{\"city\":\"杭州\"}"));

        assertThat(vo.success()).isFalse();
        assertThat(vo.error()).contains("Java调Python失败");
    }

    @Test
    @DisplayName("传输层失败重试一次后成功：retryCount 记 1，业务结果照常返回")
    void recordsRetryCountAfterTransientRecovery() throws Exception {
        stubTool();
        stubPythonSequence(new ResourceAccessException("connection reset"), okResponse("4"));

        ToolInvokeVO vo = invoke(args("{\"city\":\"杭州\"}"));

        assertThat(vo.success()).isTrue();
        ArgumentCaptor<PluginInvocationEntity> captor = ArgumentCaptor.forClass(PluginInvocationEntity.class);
        verify(invocationMapper).updateById(captor.capture());
        assertThat(captor.getValue().getRetryCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("4xx 不重试：参数错重试只会把同一个错误再打一遍")
    void doesNotRetryOnClientError() throws Exception {
        stubTool();
        RestTemplate restTemplate = mock(RestTemplate.class);
        when(restTemplate.postForObject(anyString(), any(), eq(Map.class)))
                .thenThrow(HttpClientErrorException.create(
                        org.springframework.http.HttpStatus.BAD_REQUEST, "Bad Request",
                        org.springframework.http.HttpHeaders.EMPTY,
                        new byte[0], java.nio.charset.StandardCharsets.UTF_8));
        setFieldQuietly("restTemplate", restTemplate);

        ToolInvokeVO vo = invoke(args("{\"city\":\"杭州\"}"));

        assertThat(vo.success()).isFalse();
        verify(restTemplate, times(1)).postForObject(anyString(), any(), eq(Map.class));
    }

    // ---------- 三、来源归因 ----------

    @Test
    @DisplayName("入口声明 workflow 时原样落库，并记下当时登录的用户")
    void recordsDeclaredCallerSource() throws Exception {
        stubTool();
        stubPython(okResponse("4"));

        service.invokeTool(String.valueOf(PLUGIN_ID), TOOL_CODE, args("{\"city\":\"杭州\"}"),
                "trace-1", "call-1", null, "workflow");

        assertThat(writtenInvocation().getCallerSource()).isEqualTo("workflow");
        assertThat(writtenInvocation().getCallerUserId()).isEqualTo(1001L);
    }

    @Test
    @DisplayName("来源未声明且没有 agentId 时记 unknown，不猜成 agent 流量")
    void defaultsCallerSourceToUnknown() throws Exception {
        stubTool();
        stubPython(okResponse("4"));

        invoke(args("{\"city\":\"杭州\"}"));

        assertThat(writtenInvocation().getCallerSource()).isEqualTo("unknown");
    }

    @Test
    @DisplayName("没有登录身份（调度线程）时 callerUserId 留空，但调用照常完成")
    void toleratesMissingLoginIdentity() throws Exception {
        SecurityContextHolder.clearContext();
        stubTool();
        stubPython(okResponse("4"));

        assertThat(invoke(args("{\"city\":\"杭州\"}")).success()).isTrue();
        assertThat(writtenInvocation().getCallerUserId()).isNull();
    }

    @Test
    @DisplayName("来源带空格或大写时归一成小写，避免统计口径被拆成两份")
    void normalizesCallerSource() throws Exception {
        stubTool();
        stubPython(okResponse("4"));

        service.invokeTool(String.valueOf(PLUGIN_ID), TOOL_CODE, args("{\"city\":\"杭州\"}"),
                "trace-1", "call-1", null, "  WORKFLOW ");

        assertThat(writtenInvocation().getCallerSource()).isEqualTo("workflow");
    }

    // ---------- 四、截断与限流 ----------

    @Test
    @DisplayName("入参超过 100KB 时流水里存截断标记对象，而不是整段大 JSON")
    void truncatesOversizedArguments() throws Exception {
        stubTool();
        stubPython(okResponse("4"));
        String huge = "a".repeat(200 * 1024);

        invoke(args("{\"city\":\"杭州\",\"blob\":\"" + huge + "\"}"));

        JsonNode stored = writtenInvocation().getArgsSummary();
        assertThat(stored.path("_truncated").asBoolean()).isTrue();
        assertThat(stored.path("_originalChars").asInt()).isGreaterThan(200 * 1024 - 1024);
    }

    @Test
    @DisplayName("工具输出超过 100KB 时流水存截断，但返回给调用方的仍是完整数据")
    void truncatesOversizedOutputInInvocationOnly() throws Exception {
        stubTool();
        String huge = "b".repeat(200 * 1024);
        stubPython(okResponse(huge));

        ToolInvokeVO vo = invoke(args("{\"city\":\"杭州\"}"));

        assertThat(String.valueOf(vo.data())).hasSizeGreaterThan(200 * 1024 - 1024);
        ArgumentCaptor<PluginInvocationEntity> captor = ArgumentCaptor.forClass(PluginInvocationEntity.class);
        verify(invocationMapper).updateById(captor.capture());
        assertThat(captor.getValue().getOutputSummary().path("_truncated").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("超过按插件限流上限时抛 42900，且被拒的调用不写流水")
    void rejectsWhenRateLimited() throws Exception {
        PluginServiceImpl limited = new PluginServiceImpl(pluginMapper, toolMapper, invocationMapper,
                agentMapper, objectMapper, new PluginRateLimiter(true, 1, 60_000),
                apiKeyCryptoService);
        try {
            Field attempts = PluginServiceImpl.class.getDeclaredField("pluginMaxAttempts");
            attempts.setAccessible(true);
            attempts.set(limited, 2);
            setFieldFor(limited, "aiBaseUrl", "http://ai-service:8000");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        setFieldFor(limited, "restTemplate", mock(RestTemplate.class));
        when(toolMapper.selectOne(any())).thenReturn(tool);
        RestTemplate restTemplate = mock(RestTemplate.class);
        when(restTemplate.postForObject(anyString(), any(), eq(Map.class))).thenReturn(okResponse("4"));
        setFieldFor(limited, "restTemplate", restTemplate);

        limited.invokeTool(String.valueOf(PLUGIN_ID), TOOL_CODE, args("{\"city\":\"杭州\"}"), "t", "c", null);

        assertThatThrownBy(() -> limited.invokeTool(String.valueOf(PLUGIN_ID), TOOL_CODE,
                args("{\"city\":\"杭州\"}"), "t", "c2", null))
                .hasMessageContaining("频率上限")
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.RATE_LIMITED.getCode()));
        verify(invocationMapper, times(1)).insert(any(PluginInvocationEntity.class));
    }

    @Test
    @DisplayName("错误摘要超过 1000 字时截断落库，避免一条异常把流水行撑爆")
    void truncatesLongErrorMessage() throws Exception {
        stubTool();
        String longError = "x".repeat(5000);
        Map<String, Object> failed = new HashMap<>();
        failed.put("success", false);
        failed.put("error", longError);
        stubPython(failed);

        invoke(args("{\"city\":\"杭州\"}"));

        ArgumentCaptor<PluginInvocationEntity> captor = ArgumentCaptor.forClass(PluginInvocationEntity.class);
        verify(invocationMapper).updateById(captor.capture());
        assertThat(captor.getValue().getErrorSummary()).hasSize(1000);
    }

    @Test
    @DisplayName("traceId 与 toolCallId 原样落库，链路才能从流水反查到对话")
    void keepsTraceAndToolCallId() throws Exception {
        stubTool();
        stubPython(okResponse("4"));

        service.invokeTool(String.valueOf(PLUGIN_ID), TOOL_CODE, args("{\"city\":\"杭州\"}"),
                "trace-abc", "call-xyz", null);

        PluginInvocationEntity written = writtenInvocation();
        assertThat(written.getTraceId()).isEqualTo("trace-abc");
        assertThat(written.getToolCallId()).isEqualTo("call-xyz");
        assertThat(written.getToolCode()).isEqualTo(TOOL_CODE);
    }

    @Test
    @DisplayName("用户自建插件的 code 不能占用内置命名空间，否则会冒充 system/weather 的工具")
    void rejectsReservedPluginCode() {
        CreatePluginRequestDTO request = new CreatePluginRequestDTO();
        request.setName("冒名插件");
        request.setCode("system_fake");

        assertThatThrownBy(() -> service.createPlugin(request))
                .hasMessageContaining("保留")
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.FORBIDDEN.getCode()));
    }

    private void setFieldFor(Object target, String name, Object value) {
        try {
            Field field = PluginServiceImpl.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
