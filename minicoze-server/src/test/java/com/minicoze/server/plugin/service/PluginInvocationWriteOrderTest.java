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

    private PluginServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PluginServiceImpl(pluginMapper, toolMapper, invocationMapper,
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
    @DisplayName("内置工具白名单与 plugin_tool.code 的真实取值一致")
    void builtInWhitelistMatchesRealToolCodes() {
        // BUILT_IN_TOOLS 是用来校验「要写入 plugin_tool.code 的值」的，
        // 所以它必须逐字等于真实数据里的 tool.code，不能写 plugin.code。
        //
        // 原断言写的是 http_request / math_calculator（单下划线），
        // 而那两条是 plugin.code 的值；真实 tool.code 是
        // http__request / math__calculator（双下划线）。
        // 按原断言改白名单，会让真正的内置工具被判成"非内置自定义工具"而拒绝创建。
        try {
            var field = PluginServiceImpl.class.getDeclaredField("BUILT_IN_TOOLS");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<String> whitelist = (List<String>) field.get(null);

            assertThat(whitelist)
                    .as("白名单必须与 plugin_tool.code 的真实取值逐字一致")
                    .contains("http__request", "math__calculator",
                            "system__get_current_time", "system__echo_text",
                            "weather__get_weather", "search__web_search");
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("读取 BUILT_IN_TOOLS 失败", e);
        }
    }
}