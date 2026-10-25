package com.minicoze.server.common.model.agent;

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
 */
public record AgentMetaBundle(
        List<PluginToolMeta> pluginTools,
        List<WorkflowMeta> workflows,
        List<KnowledgeBaseMeta> bases) {

    /** 空结果：三路都不查时用（如 prepare 阶段——它在事务内，不能等 IO） */
    public static AgentMetaBundle empty() {
        return new AgentMetaBundle(List.of(), List.of(), List.of());
    }

    /** 三组 id 全空 → 一个工具都没绑，不必起线程 */
    public boolean isEmpty() {
        return pluginTools.isEmpty() && workflows.isEmpty() && bases.isEmpty();
    }
}