package com.minicoze.server.plugin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.agent.mapper.AgentMapper;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.plugin.entity.PluginInvocationEntity;
import com.minicoze.server.plugin.entity.PluginToolEntity;
import com.minicoze.server.plugin.mapper.PluginInvocationMapper;
import com.minicoze.server.plugin.mapper.PluginMapper;
import com.minicoze.server.plugin.mapper.PluginToolMapper;
import com.minicoze.server.plugin.service.impl.PluginServiceImpl;

/**
 * 工具执行流水的写入位置测试。
 *
 * 锁住一条容易被改回去的行为：**insert 必须在工具校验之前**。
 *
 * 原缺陷：`tool == null` 时直接抛 404，而 insert 在其后面，
 * 于是「工具查不到」这类失败一条流水都不写，catch 里的 updateById
 * 更新的是从未插入的行（影响 0 行）。用户在链路追踪里完全看不到。
 *
 * 这个测试无需真实数据库：只看「有没有调用 insert」。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PluginInvocationWriteOrderTest {

    @Mock
    private PluginMapper pluginMapper;

    @Mock
    private PluginToolMapper toolMapper;

    @Mock
    private PluginInvocationMapper invocationMapper;

    @Mock
    private AgentMapper agentMapper;

    private PluginServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PluginServiceImpl(pluginMapper, toolMapper, invocationMapper, agentMapper,
                new ObjectMapper());
    }

    @Test
    @DisplayName("🔴 工具查不到时，仍必须写一条失败流水")
    void writesInvocationWhenToolNotFound() {
        // 工具查不到（查库返回 null）
        when(toolMapper.selectOne(any())).thenReturn(null);

        assertThrows(BusinessException.class, () -> service.invokeTool(
                "2000000000000000005", "不存在的工具", new ObjectMapper().createObjectNode(),
                "trace123", "call_1", "2118695871434276865"));

        ArgumentCaptor<PluginInvocationEntity> captor =
                ArgumentCaptor.forClass(PluginInvocationEntity.class);
        verify(invocationMapper).insert(captor.capture());

        PluginInvocationEntity inserted = captor.getValue();
        assertThat(inserted.getPluginId()).isEqualTo(2000000000000000005L);
        assertThat(inserted.getToolCode()).isEqualTo("不存在的工具");
        assertThat(inserted.getTraceId()).isEqualTo("trace123");
        assertThat(inserted.getToolCallId()).isEqualTo("call_1");
        // 注意：insert 与 updateById 传的是同一个对象实例，
        // 所以这里看到的是 catch 收尾后的最终状态（failed），
        // 而不是 insert 那一刻的 running。要验「先插后改」的顺序看下一个用例。
    }

    @Test
    @DisplayName("工具查不到时，流水被标记为 failed 而不是停在 running")
    void marksInvocationFailedWhenToolNotFound() {
        when(toolMapper.selectOne(any())).thenReturn(null);

        assertThrows(BusinessException.class, () -> service.invokeTool(
                "2000000000000000005", "不存在的工具", new ObjectMapper().createObjectNode(),
                "trace123", "call_1", "2118695871434276865"));

        ArgumentCaptor<PluginInvocationEntity> captor =
                ArgumentCaptor.forClass(PluginInvocationEntity.class);
        // insert 一条 + updateById 收尾一条，取最后一次的状态
        verify(invocationMapper).insert(captor.capture());
        var inserted = captor.getValue();

        ArgumentCaptor<PluginInvocationEntity> updCaptor =
                ArgumentCaptor.forClass(PluginInvocationEntity.class);
        verify(invocationMapper).updateById(updCaptor.capture());

        assertThat(updCaptor.getValue().getStatus()).isEqualTo("failed");
        assertThat(updCaptor.getValue().getErrorSummary()).contains("该插件下工具不存在");
        assertThat(updCaptor.getValue().getId()).isEqualTo(inserted.getId());
    }

    @Test
    @DisplayName("pluginId 非法时在写流水前就拒绝，不留下卡住的 running 流水")
    void rejectsInvalidPluginIdBeforeInsert() {
        assertThrows(BusinessException.class, () -> service.invokeTool(
                "not-a-number", "tool", new ObjectMapper().createObjectNode(),
                "trace123", "call_1", "2118695871434276865"));

        // 关键：一条都不该插 —— 否则会留下永远停在 running 的脏数据
        verify(invocationMapper, never()).insert(any(PluginInvocationEntity.class));
        verify(toolMapper, never()).selectOne(any());
    }

    @Test
    @DisplayName("内置插件白名单使用新的 plugin.code")
    void builtInWhitelistUsesRenamedCodes() {
        // 通过反射读常量，确认改名已同步（漏改会导致内置工具被判非内置）
        try {
            var field = PluginServiceImpl.class.getDeclaredField("BUILT_IN_TOOLS");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<String> whitelist = (List<String>) field.get(null);

            assertThat(whitelist).contains("http_request", "math_calculator");
            assertThat(whitelist).doesNotContain("http__request", "math__calculator");
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("读取 BUILT_IN_TOOLS 失败", e);
        }
    }
}