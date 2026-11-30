package com.minicoze.server.plugin.service;

import com.minicoze.server.plugin.support.PluginRateLimiter;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.agent.entity.AgentEntity;
import com.minicoze.server.agent.mapper.AgentMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.modelmanagement.service.ApiKeyCryptoService;
import com.minicoze.server.plugin.dto.CreatePluginRequestDTO;
import com.minicoze.server.plugin.entity.PluginEntity;
import com.minicoze.server.plugin.entity.PluginInvocationEntity;
import com.minicoze.server.plugin.entity.PluginToolEntity;
import com.minicoze.server.plugin.mapper.PluginInvocationMapper;
import com.minicoze.server.plugin.mapper.PluginMapper;
import com.minicoze.server.plugin.mapper.PluginToolMapper;
import com.minicoze.server.plugin.service.impl.PluginServiceImpl;

/**
 * 插件模块的越权校验测试。
 *
 * 锁住两条容易被当成「产品限制」删掉的规则：
 * ① 内置插件命名空间（system/weather/http/math...）不允许用户占用，
 *    否则可以伪造同名工具抢占全局 toolCode 解析；
 * ② 调用工具时携带的 agentId 必须是自己的 Agent，否则任何人都能把
 *    工具消耗记到别人账上。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PluginAuthorizationTest {

    @Mock
    private PluginMapper pluginMapper;

    @Mock
    private PluginToolMapper toolMapper;

    @Mock
    private PluginInvocationMapper invocationMapper;

    @Mock
    private AgentMapper agentMapper;

    @Mock
    private ApiKeyCryptoService apiKeyCryptoService;

    private PluginServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PluginServiceImpl(pluginMapper, toolMapper, invocationMapper, agentMapper,
                new ObjectMapper(), new PluginRateLimiter(true, 60, 60000),
                apiKeyCryptoService);
        // 默认无登录态：多数用例只关心「没有用户身份时不误伤」
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void loginAs(long userId) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(String.valueOf(userId), "n/a", Collections.emptyList()));
    }

    private CreatePluginRequestDTO pluginRequest(String code) {
        CreatePluginRequestDTO dto = new CreatePluginRequestDTO();
        dto.setName("测试插件");
        dto.setCode(code);
        return dto;
    }

    @Test
    @DisplayName("🔴 拒绝占用内置插件命名空间（system_xxx）")
    void rejectsReservedPluginCode() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createPlugin(pluginRequest("system_evil")));

        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        // 一条都不该写库：越权请求不能留下插件记录
        verify(pluginMapper, never()).insert(any(PluginEntity.class));
    }

    @Test
    @DisplayName("普通自定义 code 不受保留字影响")
    void allowsNormalPluginCode() {
        when(pluginMapper.selectCount(any())).thenReturn(0L);

        service.createPlugin(pluginRequest("my_helper"));

        verify(pluginMapper).insert(any(PluginEntity.class));
    }

    @Test
    @DisplayName("🔴 携带他人 agentId 调用工具 → 403，且不写流水")
    void rejectsForeignAgentId() {
        loginAs(100L);

        AgentEntity agent = new AgentEntity();
        agent.setId(9L);
        agent.setCreatedBy(200L);
        when(agentMapper.selectActiveById(9L)).thenReturn(agent);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.invokeTool(
                "2000000000000000005", "math_calculator", new ObjectMapper().createObjectNode(),
                "trace123", "call_1", "9"));

        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        verify(invocationMapper, never()).insert(any(PluginInvocationEntity.class));
    }

    @Test
    @DisplayName("自己的 agentId 放行（继续走正常的工具解析）")
    void allowsOwnAgentId() {
        loginAs(100L);

        AgentEntity agent = new AgentEntity();
        agent.setId(9L);
        agent.setCreatedBy(100L);
        when(agentMapper.selectActiveById(9L)).thenReturn(agent);
        // 工具查不到 → 后面会抛 404，说明已经过了归属校验
        when(toolMapper.selectOne(any())).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.invokeTool(
                "2000000000000000005", "math_calculator", new ObjectMapper().createObjectNode(),
                "trace123", "call_1", "9"));

        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
        verify(invocationMapper).insert(any(PluginInvocationEntity.class));
    }

    // ==================== toolCode 反查归属插件 ====================

    private PluginToolEntity tool(long pluginId, String code) {
        PluginToolEntity t = new PluginToolEntity();
        t.setId(pluginId + 1);
        t.setPluginId(pluginId);
        t.setCode(code);
        t.setStatus("active");
        return t;
    }

    private PluginEntity plugin(long id, String code, String status) {
        PluginEntity p = new PluginEntity();
        p.setId(id);
        p.setCode(code);
        p.setStatus(status);
        return p;
    }

    @Test
    @DisplayName("🔴 同名工具挂在多个插件下：直接报错，不再随机挑一个")
    void rejectsAmbiguousToolCode() {
        when(toolMapper.selectList(any()))
                .thenReturn(List.of(tool(11L, "get_weather"), tool(22L, "get_weather")));
        when(pluginMapper.selectBatchIds(any()))
                .thenReturn(List.of(plugin(22L, "weather_02", "active"), plugin(11L, "weather", "active")));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.getPluginIdByToolCode("get_weather"));

        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.PARAM_INVALID);
        assertThat(ex.getMessage()).contains("同时存在");
    }

    @Test
    @DisplayName("唯一候选时按插件 id 返回")
    void resolvesUniqueToolCode() {
        when(toolMapper.selectList(any())).thenReturn(List.of(tool(11L, "get_weather")));
        when(pluginMapper.selectBatchIds(any())).thenReturn(List.of(plugin(11L, "weather", "active")));

        assertThat(service.getPluginIdByToolCode("get_weather")).isEqualTo(11L);
    }

    @Test
    @DisplayName("工具所属插件已下线时按不存在处理")
    void rejectsToolUnderDisabledPlugin() {
        when(toolMapper.selectList(any())).thenReturn(List.of(tool(11L, "get_weather")));
        when(pluginMapper.selectBatchIds(any())).thenReturn(List.of(plugin(11L, "weather", "disabled")));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.getPluginIdByToolCode("get_weather"));

        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
    }
}
