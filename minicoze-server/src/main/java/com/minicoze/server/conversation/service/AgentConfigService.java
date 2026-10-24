package com.minicoze.server.conversation.service;

import com.minicoze.server.common.model.AgentRuntimeContext;

 /**
 * 装配 {@link AgentRuntimeContext}（调核心 A / 核心 D 取配置）。
 *
 * 🔴 模型连接信息按 Agent 动态取：baseUrl / apiKey /
 * modelName 全部来自核心 D 的 model_config（API Key 由核心 D
 * 用 AES-256-GCM 解密后给出），不用固定配置项——不同 Agent 可挂不同
 * 服务商（百炼 / DeepSeek / Kimi…），固定配置会把全平台锁死成一家。
 *
 * ⚠️ 跨模块调用纪律（docs/08 §4.2.6）：
 * 实现类只允许注入对方 Service 接口，禁止引对方 Mapper / Entity / ServiceImpl。
 * 一期核心 A（甘家源）与核心 D 的持久层尚未就绪，故先提供占位实现，
 * 联调时改为注入对方的 Service 即可，本接口签名不变。
 */
public interface AgentConfigService {

     /**
     * 装配 Agent 配置。
     *
     * 🔴 必须校验已发布：对应团队错误码 40903 Agent 尚未发布——
     * published_version_id 为空说明还是草稿态，拿不到正式配置就该拒绝执行，
     * 而不是带着 null 跑出一个莫名其妙的结果。
     *
     * @param isPreview 预览态：用草稿配置，不校验发布状态
     * @throws com.minicoze.server.common.exception.BusinessException
     *         40401 模型配置不存在 / 40903 Agent 尚未发布
     */
    AgentRuntimeContext.AgentConfig build(Long agentId, boolean isPreview);

    /**
     * 取该 Agent 当前生效版本配置的历史对话轮数上限。
     *
     * 🔴 <b>「轮」= 一问一答</b>：一轮对应 2 条消息（USER + ASSISTANT）。
     * 返回 5 表示上下文最多带最近 5 轮 = 10 条消息。
     *
     * 🔴 <b>为什么单独开一个方法而不是塞进 {@link #build}</b>：
     * 历史消息由调用方从 message 表查，截断条数必须<b>先知道轮数才能查</b>，
     * 顺序上「取轮数」必须在「查历史」之前。塞进 AgentConfig 就得先装配
     * 整个配置再回头查历史，多一次无用装配。
     *
     * @param isPreview 预览态：用草稿配置
     * @return 历史轮数；核心 A 未接入或字段未配置时返回默认值（不返回 null，
     *         调用方不必处理 null）
     */
    int historyTurns(Long agentId, boolean isPreview);

     /**
     * 装配完整上下文（含历史消息与本轮输入）。
     *
     * @param conversationId 业务会话 ID（conversation.id，BIGINT 雪花），透传给
     *                       Python 供知识库检索写 retrieve_trace.conversation_id。可空。
     *                       ⚠️ 声明为 Long 而非 String：它与
     *                       ChatRequestDTO.conversationId（前端入参，String）
     *                       是两个位置的字段——前端契约因 JS 精度必须用字符串，
     *                       服务端内部链路统一用数值类型，不要把前者的形态泄漏到后者。
     */
    AgentRuntimeContext buildContext(Long agentId, boolean isPreview,
                                     java.util.List<AgentRuntimeContext.AgentMessage> history,
                                     String content,
                                     java.util.Map<String, Object> variables,
                                     Long conversationId);
}
