package com.minicoze.server.plugin.service;

import com.minicoze.server.plugin.support.PluginRateLimiter;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.modelmanagement.service.ApiKeyCryptoService;
import com.minicoze.server.agent.mapper.AgentMapper;
import com.minicoze.server.plugin.entity.PluginInvocationEntity;
import com.minicoze.server.plugin.entity.PluginToolEntity;
import com.minicoze.server.plugin.mapper.PluginInvocationMapper;
import com.minicoze.server.plugin.mapper.PluginMapper;
import com.minicoze.server.plugin.mapper.PluginToolMapper;
import com.minicoze.server.plugin.service.impl.PluginServiceImpl;
import com.minicoze.server.plugin.vo.ToolInvokeVO;

/**
 * 插件调用流水的「来源三列」测试。
 *
 * <p>锁住三件事：入口声明的来源必须原样落库；没有声明的入口不能被猜成
 * 线上 Agent；传输层重试的次数必须记下来——否则「工具慢」和
 * 「第一次连不上、第二次才成功」在统计里长得一模一样。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PluginInvocationCallerTest {

    private static final long PLUGIN_ID = 2000000000000000005L;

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

    private PluginServiceImpl service;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() throws Exception {
        service = new PluginServiceImpl(pluginMapper, toolMapper, invocationMapper, agentMapper,
                objectMapper, new PluginRateLimiter(true, 60, 60000),
                apiKeyCryptoService);
        // 单测不走 Spring 注入，@Value 字段是 0（等于不重试），这里按生产默认值补上
        setField("pluginMaxAttempts", 2);
        setField("pluginRetryBackoffMs", 1L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("1001", null, List.of()));
        PluginToolEntity tool = new PluginToolEntity();
        tool.setId(1L);
        tool.setPluginId(PLUGIN_ID);
        tool.setCode("calculator");
        when(toolMapper.selectOne(any())).thenReturn(tool);
    }

    private void setField(String name, Object value) throws Exception {
        java.lang.reflect.Field field = PluginServiceImpl.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(service, value);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("入口声明的来源原样落库，同时记下当时登录的用户")
    void recordsExplicitCallerSourceAndUser() throws Exception {
        stubRestTemplate(successResponse());

        service.invokeTool(String.valueOf(PLUGIN_ID), "calculator", objectMapper.createObjectNode(),
                "trace-1", "call-1", null, "workflow");

        PluginInvocationEntity written = lastWritten();
        assertThat(written.getCallerSource()).isEqualTo("workflow");
        assertThat(written.getCallerUserId()).isEqualTo(1001L);
        assertThat(written.getRetryCount()).isZero();
    }

    @Test
    @DisplayName("没声明来源时不猜前缀：有 agentId 记 agent，没有记 unknown")
    void derivesCallerSourceWhenNotProvided() throws Exception {
        stubRestTemplate(successResponse());

        service.invokeTool(String.valueOf(PLUGIN_ID), "calculator", objectMapper.createObjectNode(),
                "trace-1", "call-1", null);

        // 无 agentId、无来源 → unknown，而不是被当成线上 Agent 流量
        assertThat(lastWritten().getCallerSource()).isEqualTo("unknown");
    }

    @Test
    @DisplayName("传输层重试过就记次数，别的入口不必再从耗时里猜")
    void recordsRetryCount() throws Exception {
        RestTemplate restTemplate = mock(RestTemplate.class);
        when(restTemplate.postForObject(anyString(), any(), eq(Map.class)))
                .thenThrow(new ResourceAccessException("connection reset"))
                .thenReturn(successResponse());
        java.lang.reflect.Field field = PluginServiceImpl.class.getDeclaredField("restTemplate");
        field.setAccessible(true);
        field.set(service, restTemplate);

        ToolInvokeVO vo = service.invokeTool(String.valueOf(PLUGIN_ID), "calculator",
                objectMapper.createObjectNode(), "trace-1", "call-1", null, "eval");

        assertThat(vo.success()).isTrue();
        PluginInvocationEntity written = lastWritten();
        assertThat(written.getRetryCount()).isEqualTo(1);
        assertThat(written.getCallerSource()).isEqualTo("eval");
    }

    private void stubRestTemplate(Map<String, Object> response) throws Exception {
        RestTemplate restTemplate = mock(RestTemplate.class);
        when(restTemplate.postForObject(anyString(), any(), eq(Map.class))).thenReturn(response);
        java.lang.reflect.Field field = PluginServiceImpl.class.getDeclaredField("restTemplate");
        field.setAccessible(true);
        field.set(service, restTemplate);
    }

    private Map<String, Object> successResponse() {
        Map<String, Object> response = new HashMap<>();
        response.put("success", true);
        response.put("data", Map.of("value", "4"));
        response.put("durationMs", 12);
        return response;
    }

    /**
     * 取最后一次写库的那份实体。
     *
     * <p>同一对象先 insert 再 updateById，读 insert 的 captor 就能看到收尾后的状态。
     */
    private PluginInvocationEntity lastWritten() {
        ArgumentCaptor<PluginInvocationEntity> captor =
                ArgumentCaptor.forClass(PluginInvocationEntity.class);
        verify(invocationMapper).insert(captor.capture());
        return captor.getValue();
    }
}
