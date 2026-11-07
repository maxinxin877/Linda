package com.minicoze.server.plugin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.plugin.entity.PluginEntity;
import com.minicoze.server.plugin.entity.PluginInvocationEntity;
import com.minicoze.server.plugin.mapper.PluginInvocationMapper;
import com.minicoze.server.plugin.mapper.PluginMapper;
import com.minicoze.server.plugin.service.impl.PluginInvocationQueryServiceImpl;
import com.minicoze.server.plugin.vo.PluginInvocationVO;

/**
 * 链路钻取：插件调用明细查询的行为测试。
 *
 * 为什么值得单独钉：这三条钻取接口的入参只有一个 traceId，而 trace_id 列本身不带 user_id。
 * 归属校验放在 Controller（先走 traceService.detail），因此本层不能在查不到时抛异常、
 * 也不能顺手去查 agent_trace —— 那样会把「有数据」和「有权限」两件事混在一起。
 *
 * 另外钉死两个容易被改坏的点：
 * - 插件被软删除后，历史调用记录必须仍然可读，pluginName 允许为 null，而不是整条记录消失；
 * - 空结果时不要再去查插件表（一次多余查询在链路页里会被放大成 N 次）。
 */
class PluginInvocationQueryServiceTest {

    private final PluginInvocationMapper invocationMapper = Mockito.mock(PluginInvocationMapper.class);
    private final PluginMapper pluginMapper = Mockito.mock(PluginMapper.class);
    private final PluginInvocationQueryService service =
            new PluginInvocationQueryServiceImpl(invocationMapper, pluginMapper);

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("按 traceId 查出调用明细，并补上插件名")
    void mapsInvocationWithPluginName() {
        PluginInvocationEntity row = invocation(1001L, 2001L, "e2e__echo", "success");
        ObjectNode args = objectMapper.createObjectNode().put("text", "hi");
        ObjectNode output = objectMapper.createObjectNode().put("ok", true);
        row.setArgsSummary(args);
        row.setOutputSummary(output);
        row.setToolCallId("call-1");
        row.setDurationMs(74);
        row.setStartedAt(LocalDateTime.of(2026, 11, 5, 23, 11, 26));
        row.setFinishedAt(LocalDateTime.of(2026, 11, 5, 23, 11, 26));

        PluginEntity plugin = new PluginEntity();
        plugin.setId(2001L);
        plugin.setName("联调插件");

        when(invocationMapper.selectList(any())).thenReturn(List.of(row));
        when(pluginMapper.selectBatchIds(any())).thenReturn(List.of(plugin));

        List<PluginInvocationVO> result = service.listByTraceId("1300c2b0431e4c81b3b5aa289b4e109e");

        assertThat(result).hasSize(1);
        PluginInvocationVO vo = result.get(0);
        assertThat(vo.pluginName()).isEqualTo("联调插件");
        assertThat(vo.toolCode()).isEqualTo("e2e__echo");
        assertThat(vo.toolCallId()).isEqualTo("call-1");
        assertThat(vo.durationMs()).isEqualTo(74);
        assertThat(vo.args()).isEqualTo(args);
        assertThat(vo.output()).isEqualTo(output);
        assertThat(vo.startedAt()).isEqualTo("2026-11-05T23:11:26+08:00");
    }

    @Test
    @DisplayName("插件已被删除时，记录仍返回但插件名为 null")
    void keepsRecordWhenPluginIsGone() {
        PluginInvocationEntity row = invocation(1002L, 2002L, "e2e__gone", "success");
        when(invocationMapper.selectList(any())).thenReturn(List.of(row));
        when(pluginMapper.selectBatchIds(any())).thenReturn(List.of());

        List<PluginInvocationVO> result = service.listByTraceId("1300c2b0431e4c81b3b5aa289b4e109e");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).pluginName()).isNull();
        assertThat(result.get(0).pluginId()).isEqualTo(2002L);
    }

    @Test
    @DisplayName("该链路没调过插件时返回空列表，且不再查插件表")
    void emptyResultSkipsPluginLookup() {
        when(invocationMapper.selectList(any())).thenReturn(List.of());

        assertThat(service.listByTraceId("1300c2b0431e4c81b3b5aa289b4e109e")).isEmpty();
        verify(pluginMapper, never()).selectBatchIds(any());
    }

    private PluginInvocationEntity invocation(Long id, Long pluginId, String toolCode, String status) {
        PluginInvocationEntity row = new PluginInvocationEntity();
        row.setId(id);
        row.setPluginId(pluginId);
        row.setTraceId("1300c2b0431e4c81b3b5aa289b4e109e");
        row.setToolCode(toolCode);
        row.setStatus(status);
        return row;
    }
}