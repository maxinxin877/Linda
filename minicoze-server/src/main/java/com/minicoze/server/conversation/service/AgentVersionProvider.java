package com.minicoze.server.conversation.service;

 /**
 * Agent 版本信息提供者（核心 E 预留的占位契约，等核心 A 实现）。
 *
 * 核心 E 运行时需要知道「当前生效的 Agent 版本」的两件事：
 * ① agent_version.model_config_id —— 关联哪个模型配置；
 * ② agent_version.history_turns  —— 上下文带几轮历史对话。
 * 这两个字段都在核心 A 的 agent / agent_version 两张表里，核心 E 不碰。
 *
 * ⚠️ 核心 A 侧要负责的：
 *
 * 按 isPreview 区分版本来源：预览态取 agent.current_draft_id
 *   对应的版本行，正式运行取 agent.published_version_id 对应的版本行；
 *   正式运行时校验已发布——published_version_id 为空说明还是草稿态，
 *   应抛业务码 40903 Agent 尚未发布，而不是带着 null 继续跑。
 *
 */
public interface AgentVersionProvider {

     /**
     * 取 Agent 当前生效版本的模型配置 id。
     *
     * @param agentId   核心 A 的 agent.id
     * @param isPreview 预览态：用草稿配置，不校验发布状态
     * @return agent_version.model_config_id；草稿态可为空（文档：草稿可空，发布时必填）
     */
    Long findModelConfigId(Long agentId, boolean isPreview);

    /**
     * 取 Agent 当前生效版本的历史对话轮数上限。
     *
     * <p>🔴 <b>「轮」= 一问一答</b>：一轮对应 2 条消息
     * （一条 USER + 一条 ASSISTANT）。传 3 表示上下文最多带最近 3 轮，
     * 即 6 条消息。
     *
     * <p>🔴 <b>返回 null 的语义是「未配置」而不是「不带历史」</b>：
     * 核心 A 未接入时本方法返回 null，此时核心 E 走自己的默认轮数，
     * 不能当成 0（0 会把历史全砍掉，等于关闭多轮对话能力）。
     * 真正的 0 由调用方显式传入。
     *
     * @param agentId   核心 A 的 agent.id
     * @param isPreview 预览态：用草稿配置
     * @return agent_version.history_turns；null = 该字段未配置/核心 A 未接入
     */
    Integer findHistoryTurns(Long agentId, boolean isPreview);
}
