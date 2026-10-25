package com.minicoze.server.conversation.service;

import java.util.List;

import com.minicoze.server.common.model.agent.KnowledgeBaseMeta;

/**
 * 知识库元数据端口（数据来源：核心 B）。定义在本模块的理由见 {@link PluginToolPort}。
 *
 * 不只要 id，还要 name 与 description——这两项要写进给模型的工具描述，否则模型
 * 不知道该查哪个库、该用什么检索词。
 *
 * 🔴 当前状态：本路唯一未通。核心 B 的 {@code knowledge_base} 表尚未落地，故无实现，
 * 装配侧 {@code getIfAvailable()} 拿到 null 后降级为 {@code extra.knowledgeEnabled=false}
 * （Python 侧不暴露检索工具）。
 *
 * 表落地后两种走法二选一，不要都做：
 * ① 核心 B 提供批量查询 → 加适配器映射；② 核心 B 只给「按 agentId 列绑定」→
 * 适配器内部先查绑定再查库，本接口签名不变（推荐：绑定归谁管就由谁在适配器里消化）。
 */
public interface KnowledgeBasePort {

    /**
     * 批量取知识库元数据。
     *
     * 🔴 {@code kbIds} 来自核心 A 下发的绑定关系，本模块不查绑定表（绑定归核心 A 管）。
     *
     * @param kbIds 待查 knowledge_base.id。🔴 null 或空必须返回空列表，不能退化成查全量
     * @return 查不到时返回空列表，不返回 null
     */
    List<KnowledgeBaseMeta> listBases(List<Long> kbIds);
}