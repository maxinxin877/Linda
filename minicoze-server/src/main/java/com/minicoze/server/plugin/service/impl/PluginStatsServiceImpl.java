package com.minicoze.server.plugin.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.constant.LocalTimeUtils;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.plugin.entity.PluginInvocationEntity;
import com.minicoze.server.plugin.mapper.PluginInvocationMapper;
import com.minicoze.server.plugin.service.PluginStatsService;
import com.minicoze.server.plugin.vo.PluginInvocationVO;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 插件调用统计实现。
 *
 * <p>设计取舍：不新建统计表、不做定时汇总，直接在 {@code plugin_invocation} 上聚合。
 * 理由是一期的数据量（几百到几万行）下实时聚合足够快，且已有
 * {@code idx_invocation_plugin_time(plugin_id, started_at)} 支撑最常见的「按插件 + 时间窗」。
 * 真到百万行再加按天汇总表，那时才需要物化 —— 现在加等于凭空多一层不一致。
 *
 * <p>时间窗语义：{@code from} 含、{@code to} 不含。这比「整天包含」更好推理，
 * 也让「今天」直接写成 from=今天 00:00、to=明天 00:00，不用在 SQL 里补 23:59:59。
 *
 * <p>为什么要在这里自己解析时间字符串：契约规定浏览器出入参一律字符串，
 * 直接把这个字符串塞进 SQL 会和 PG 的 timestamp 比较时报类型错；
 * 解析失败按参数错误（40000）返回，而不是静默忽略条件返回全量数据 ——
 * 静默忽略最危险，前端会以为「筛选生效了」。
 */
@Service
public class PluginStatsServiceImpl implements PluginStatsService {

    private final PluginInvocationMapper invocationMapper;

    public PluginStatsServiceImpl(PluginInvocationMapper invocationMapper) {
        this.invocationMapper = invocationMapper;
    }

    @Override
    public Map<String, Object> overview(String from, String to) {
        LocalDateTime fromTime = parseTime(from, "from");
        LocalDateTime toTime = parseTime(to, "to");

        // 用一条 SQL 出全部计数：分别查五次会让「总数」与「成功数」落在不同快照上，
        // 并发写入时两个数字加起来可能不等于总数，看板会自己打自己。
        QueryWrapper<PluginInvocationEntity> wrapper = new QueryWrapper<>();
        wrapper.select(
                "COUNT(*) AS total",
                "SUM(CASE WHEN status = 'success' THEN 1 ELSE 0 END) AS success_cnt",
                "SUM(CASE WHEN status = 'failed' THEN 1 ELSE 0 END) AS failed_cnt",
                "SUM(CASE WHEN status = 'running' THEN 1 ELSE 0 END) AS running_cnt",
                "AVG(duration_ms) AS avg_ms",
                "MAX(duration_ms) AS max_ms",
                "CAST(PERCENTILE_CONT(0.9) WITHIN GROUP (ORDER BY duration_ms) AS INTEGER) AS p90_ms");
        applyTimeWindow(wrapper, fromTime, toTime);

        Map<String, Object> raw = invocationMapper.selectMaps(wrapper).stream()
                .findFirst()
                .orElse(Map.of());

        long total = asLong(raw.get("total"));
        long success = asLong(raw.get("success_cnt"));
        long failed = asLong(raw.get("failed_cnt"));
        long running = asLong(raw.get("running_cnt"));
        long finished = success + failed;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", total);
        result.put("success", success);
        result.put("failed", failed);
        result.put("running", running);
        // 成功率只在「已结束」的调用上算：把 running 计入分母会让看板在跑批时忽高忽低，
        // 那不是成功率，是进度条。
        result.put("successRate", finished == 0 ? null : round4((double) success / finished));
        result.put("avgDurationMs", asRoundedInt(raw.get("avg_ms")));
        result.put("maxDurationMs", asRoundedInt(asLong(raw.get("max_ms"))));
        result.put("p90DurationMs", asRoundedInt(asLong(raw.get("p90_ms"))));
        result.put("from", from);
        result.put("to", to);
        return result;
    }

    @Override
    public List<Map<String, Object>> statsByTool(String pluginId, String from, String to) {
        Long id = parseId(pluginId, "pluginId");
        LocalDateTime fromTime = parseTime(from, "from");
        LocalDateTime toTime = parseTime(to, "to");

        QueryWrapper<PluginInvocationEntity> wrapper = new QueryWrapper<>();
        wrapper.select(
                "tool_code AS tool_code",
                "COUNT(*) AS total",
                "SUM(CASE WHEN status = 'success' THEN 1 ELSE 0 END) AS success_cnt",
                "SUM(CASE WHEN status = 'failed' THEN 1 ELSE 0 END) AS failed_cnt",
                "AVG(duration_ms) AS avg_ms",
                "MAX(duration_ms) AS max_ms");
        wrapper.eq("plugin_id", id);
        applyTimeWindow(wrapper, fromTime, toTime);
        wrapper.groupBy("tool_code");
        wrapper.orderByDesc("total");

        List<Map<String, Object>> rows = invocationMapper.selectMaps(wrapper);
        List<Map<String, Object>> result = new ArrayList<>(rows.size());
        for (Map<String, Object> raw : rows) {
            long total = asLong(raw.get("total"));
            long success = asLong(raw.get("success_cnt"));
            long failed = asLong(raw.get("failed_cnt"));
            long finished = success + failed;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("toolCode", raw.get("tool_code"));
            item.put("total", total);
            item.put("success", success);
            item.put("failed", failed);
            item.put("successRate", finished == 0 ? null : round4((double) success / finished));
            item.put("avgDurationMs", asRoundedInt(raw.get("avg_ms")));
            item.put("maxDurationMs", asRoundedInt(asLong(raw.get("max_ms"))));
            result.add(item);
        }
        return result;
    }

    @Override
    public Map<String, Object> listInvocations(String pluginId, String toolCode, String status,
                                               String from, String to, int page, int pageSize) {
        return listInvocations(pluginId, toolCode, status, null, from, to, page, pageSize);
    }

    @Override
    public Map<String, Object> listInvocations(String pluginId, String toolCode, String status,
                                               String callerSource, String from, String to,
                                               int page, int pageSize) {
        Long id = (pluginId == null || pluginId.isBlank()) ? null : parseId(pluginId, "pluginId");
        LocalDateTime fromTime = parseTime(from, "from");
        LocalDateTime toTime = parseTime(to, "to");
        int safePage = page < 1 ? 1 : page;
        int safeSize = pageSize < 1 ? 20 : Math.min(pageSize, 100);

        LambdaQueryWrapper<PluginInvocationEntity> wrapper = new LambdaQueryWrapper<>();
        if (id != null) {
            wrapper.eq(PluginInvocationEntity::getPluginId, id);
        }
        if (toolCode != null && !toolCode.isBlank()) {
            wrapper.eq(PluginInvocationEntity::getToolCode, toolCode.trim());
        }
        if (status != null && !status.isBlank()) {
            wrapper.eq(PluginInvocationEntity::getStatus, status.trim());
        }
        if (callerSource != null && !callerSource.isBlank()) {
            wrapper.eq(PluginInvocationEntity::getCallerSource, callerSource.trim().toLowerCase());
        }
        if (fromTime != null) {
            wrapper.ge(PluginInvocationEntity::getStartedAt, fromTime);
        }
        if (toTime != null) {
            wrapper.lt(PluginInvocationEntity::getStartedAt, toTime);
        }
        // 按开始时间倒序：看板第一眼要的是「最近发生了什么」；
        // 再按 id 兜底，避免同一毫秒内多条记录在翻页时前后跳。
        wrapper.orderByDesc(PluginInvocationEntity::getStartedAt)
                .orderByDesc(PluginInvocationEntity::getId);

        Page<PluginInvocationEntity> result = invocationMapper.selectPage(
                Page.of(safePage, safeSize), wrapper);

        List<PluginInvocationVO> list = new ArrayList<>(result.getRecords().size());
        for (PluginInvocationEntity entity : result.getRecords()) {
            list.add(toVO(entity));
        }

        Map<String, Object> data = new HashMap<>();
        data.put("total", result.getTotal());
        data.put("page", safePage);
        data.put("pageSize", safeSize);
        data.put("list", list);
        return data;
    }

    @Override
    public PluginInvocationVO toVO(PluginInvocationEntity entity) {
        if (entity == null) {
            return null;
        }
        return new PluginInvocationVO(
                entity.getId(),
                entity.getPluginId(),
                null,
                entity.getToolCode(),
                entity.getStatus(),
                entity.getToolCallId(),
                entity.getMessageId(),
                entity.getArgsSummary(),
                entity.getOutputSummary(),
                entity.getErrorSummary(),
                entity.getDurationMs(),
                LocalTimeUtils.format(entity.getStartedAt()),
                LocalTimeUtils.format(entity.getFinishedAt()),
                entity.getCallerSource(),
                entity.getCallerUserId(),
                entity.getRetryCount());
    }

    private void applyTimeWindow(QueryWrapper<PluginInvocationEntity> wrapper,
                                 LocalDateTime fromTime, LocalDateTime toTime) {
        if (fromTime != null) {
            wrapper.ge("started_at", fromTime);
        }
        if (toTime != null) {
            wrapper.lt("started_at", toTime);
        }
    }

    /**
     * 解析时间参数。支持 {@code yyyy-MM-dd}（按当天 00:00）与 {@code yyyy-MM-ddTHH:mm:ss}。
     *
     * <p>不引入 DateUtils：只有两种格式，多一层依赖反而让「到底按哪个时区解析」
     * 更难确定。这里一律按服务器本地时区，与 {@code LocalDateTime.now()} 写库口径一致。
     */
    private LocalDateTime parseTime(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        try {
            if (value.length() == 10) {
                return LocalDate.parse(value).atStartOfDay();
            }
            return LocalDateTime.parse(value.replace(' ', 'T'));
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "时间参数 " + field + " 格式非法（应为 yyyy-MM-dd 或 yyyy-MM-ddTHH:mm:ss）: " + raw);
        }
    }

    private Long parseId(String raw, String field) {
        try {
            return Long.parseLong(raw.trim());
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, field + " 必须是整数: " + raw);
        }
    }

    private long asLong(Object value) {
        if (value == null) {
            return 0L;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (Exception e) {
            return 0L;
        }
    }

    /** 聚合结果可能是 BigDecimal / Double / Long，统一四舍五入成整数毫秒 */
    private Integer asRoundedInt(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return (int) Math.round(number.doubleValue());
        }
        try {
            return (int) Math.round(Double.parseDouble(String.valueOf(value)));
        } catch (Exception e) {
            return null;
        }
    }

    private Integer asRoundedInt(long value) {
        return value == 0L ? null : (int) value;
    }

    private Double round4(double value) {
        return Math.round(value * 10000d) / 10000d;
    }
}
