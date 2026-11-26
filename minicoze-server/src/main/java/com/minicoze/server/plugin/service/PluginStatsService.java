package com.minicoze.server.plugin.service;

import com.minicoze.server.plugin.vo.PluginInvocationVO;

import java.util.List;
import java.util.Map;

/**
 * 插件调用统计与明细查询。
 *
 * <p>为什么单独一个接口，而不是塞进 {@link PluginService}：
 * 插件本身的增删改查是写侧，统计是只读聚合，两者的读写路径、权限关注点、
 * 压力特征都不一样（统计会被前端轮询）。分开后 {@code PluginService} 的
 * 实现类（含测试里的匿名实现）不需要为统计新增方法而被迫改一遍。
 *
 * <p>为什么全部返回 {@code Map} 而不是逐个定义 VO：聚合结果的形状随指标变化
 * （加一个 P99 就多一个键），用 VO 会逼着每加一个指标就改一次契约；
 * 这一层是「数字面板」，字段名即契约，前端按名取值即可。
 */
public interface PluginStatsService {

    /**
     * 全局概览：总调用数、成功/失败/进行中、耗时分布。
     *
     * @param from 起始时间（含），格式 {@code yyyy-MM-dd} 或 ISO 时间，可为 null
     * @param to   结束时间（不含），同上
     */
    Map<String, Object> overview(String from, String to);

    /**
     * 单个插件下按工具聚合的成功率与耗时。
     *
     * @param pluginId 插件 ID（字符串形态的雪花 ID）
     */
    List<Map<String, Object>> statsByTool(String pluginId, String from, String to);

    /**
     * 调用明细分页。用于钻取「哪几次调用失败了」。
     */
    Map<String, Object> listInvocations(String pluginId, String toolCode, String status,
                                        String from, String to, int page, int pageSize);

    /**
     * 同 {@link #listInvocations}，多一个来源过滤。
     *
     * <p>为什么需要：看板要能回答「这波失败是评测批次打出来的，还是线上 Agent 打出来的」。
     * 不区分来源时一次「失败率上升」会被评测流量污染，判断不了要不要回滚。
     *
     * <p>用 default 实现是为了不打断已有实现与测试里的匿名实现：
     * 不传来源等同不过滤。
     *
     * @param callerSource agent / workflow / eval / manual / api，空表示不过滤
     */
    default Map<String, Object> listInvocations(String pluginId, String toolCode, String status,
                                                String callerSource, String from, String to,
                                                int page, int pageSize) {
        return listInvocations(pluginId, toolCode, status, from, to, page, pageSize);
    }

    /** 单条流水的展示形态（明细与链路钻取共用同一套字段） */
    PluginInvocationVO toVO(com.minicoze.server.plugin.entity.PluginInvocationEntity entity);
}
