package com.minicoze.server.common.exception.agent;

import java.util.List;

/**
 * 三路工具元数据的查询结果集合。
 *
 * 只是把三个 List 打包，避免 build / buildTools / buildExtra 之间反复穿参。
 * 放在 common 而不是实现类内部类，是因为它要出现在
 * AgentConfigService 的接口签名上（prepare 阶段传 empty()，
 * streamTo 阶段传真实结果）。
 *
 * 三个字段都保证非 null，拿不到就是空列表——消费方不必判空。
 *
 * @param pluginTools 插件工具（核心 F）
 * @param workflows   工作流（核心 C）
 * @param bases       知识库（核心 B）
 * @param degraded    本次查询失败/超时而降级的通道，取值 {@code plugins} /
 *                    {@code workflows} / {@code kbs}，正常为空列表。
 *                    <p>为什么要带出来：降级若只打 WARN 日志，用户感知是「Agent 忽然
 *                    不查知识库了」，而日志跨请求混杂、只能靠 traceId 手 grep，
 *                    事后无法统计「这个 Agent 今天有多少轮丢了知识库」。
 *                    带进 {@code extra} 透传给 Python 后，降级至少可被观测、可被计数。
 *                    <p>与「本来就没绑」严格区分：没绑 = 该通道 id 为空、根本没发起查询，
 *                    <b>不算降级</b>；只有「绑了但没查回来」才进本列表。
 */
public record AgentMetaBundle(
        List<PluginToolMeta> pluginTools,
        List<WorkflowMeta> workflows,
        List<KnowledgeBaseMeta> bases,
        List<String> degraded) {

    /**
     * 三参数兼容构造：{@code degraded} 默认空列表。
     *
     * <p>保留它是因为绝大多数调用点（prepare 阶段、各测试）只关心前三个字段，
     * 让它们不必为「不降级」这个最常见情况多写一个 {@code List.of()}。
     */
    public AgentMetaBundle(List<PluginToolMeta> pluginTools,
                           List<WorkflowMeta> workflows,
                           List<KnowledgeBaseMeta> bases) {
        this(pluginTools, workflows, bases, List.of());
    }

    /** 空结果：三路都不查时用（如 prepare 阶段——它在事务内，不能等 IO）。
     *  <p>degraded 也是空：prepare 阶段压根没发起查询，不存在「降级」。 */
    public static AgentMetaBundle empty() {
        return new AgentMetaBundle(List.of(), List.of(), List.of(), List.of());
    }

    /** 三组 id 全空 → 一个工具都没绑，不必起线程 */
    public boolean isEmpty() {
        return pluginTools.isEmpty() && workflows.isEmpty() && bases.isEmpty();
    }
}