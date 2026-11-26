package com.minicoze.server.plugin.service.impl;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.minicoze.server.common.constant.LocalTimeUtils;
import com.minicoze.server.plugin.entity.PluginEntity;
import com.minicoze.server.plugin.entity.PluginInvocationEntity;
import com.minicoze.server.plugin.mapper.PluginInvocationMapper;
import com.minicoze.server.plugin.mapper.PluginMapper;
import com.minicoze.server.plugin.service.PluginInvocationQueryService;
import com.minicoze.server.plugin.vo.PluginInvocationVO;

/**
 * 链路钻取：插件调用明细查询实现。
 *
 * 插件名单独回查一次，而不是在 sql 里 join：plugin 可能已被软删除，
 * join 会让整行消失，而链路追踪恰恰要看"调过但插件已没了"的历史，
 * 所以这里保留调用记录、插件名允许为 null。
 */
@Service
public class PluginInvocationQueryServiceImpl implements PluginInvocationQueryService {

    private final PluginInvocationMapper invocationMapper;
    private final PluginMapper pluginMapper;

    public PluginInvocationQueryServiceImpl(PluginInvocationMapper invocationMapper,
            PluginMapper pluginMapper) {
        this.invocationMapper = invocationMapper;
        this.pluginMapper = pluginMapper;
    }

    @Override
    public List<PluginInvocationVO> listByTraceId(String traceId) {
        if (traceId == null || traceId.isBlank()) {
            return List.of();
        }
        List<PluginInvocationEntity> rows = invocationMapper.selectList(
                new LambdaQueryWrapper<PluginInvocationEntity>()
                        .eq(PluginInvocationEntity::getTraceId, traceId)
                        .orderByAsc(PluginInvocationEntity::getStartedAt)
                        .orderByAsc(PluginInvocationEntity::getId));
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, String> pluginNames = loadPluginNames(rows);
        List<PluginInvocationVO> result = new ArrayList<>(rows.size());
        for (PluginInvocationEntity e : rows) {
            result.add(new PluginInvocationVO(
                    e.getId(),
                    e.getPluginId(),
                    e.getPluginId() == null ? null : pluginNames.get(e.getPluginId()),
                    e.getToolCode(),
                    e.getStatus(),
                    e.getToolCallId(),
                    e.getMessageId(),
                    e.getArgsSummary(),
                    e.getOutputSummary(),
                    e.getErrorSummary(),
                    e.getDurationMs(),
                    LocalTimeUtils.format(e.getStartedAt()),
                    LocalTimeUtils.format(e.getFinishedAt()),
                    e.getCallerSource(),
                    e.getCallerUserId(),
                    e.getRetryCount()));
        }
        return result;
    }

    /**
     * 批量取插件名。用 selectBatchIds 而不是逐条查，避免 N+1；
     * 已软删除的插件仍能被取到名字，保证历史链路可读。
     */
    private Map<Long, String> loadPluginNames(List<PluginInvocationEntity> rows) {
        Set<Long> ids = new LinkedHashSet<>();
        for (PluginInvocationEntity e : rows) {
            if (e.getPluginId() != null) {
                ids.add(e.getPluginId());
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> names = new HashMap<>(ids.size());
        for (PluginEntity p : pluginMapper.selectBatchIds(ids)) {
            names.put(p.getId(), p.getName());
        }
        return names;
    }
}