package com.minicoze.server.conversation.service;

import com.minicoze.server.common.exception.AgentRuntimeContext;
import com.minicoze.server.common.exception.agent.AgentInfo;
import com.minicoze.server.common.exception.agent.AgentMetaBundle;

/**
 * 装配 {@link AgentRuntimeContext}。
 *
 * 模型连接信息按 Agent 动态取（baseUrl / apiKey / modelName 来自基础 D 的 model_config，
 * API Key 由基础 D 解密后给出）——不同 Agent 可挂不同服务商，固定配置会把全平台锁死成一家。
 *
 * 方法一律收 {@link AgentInfo} 而非 agentId：一次对话只查一次核心 A，查好后放进
 * {@code ChatPrepare} 供后续复用。
 *
 * 跨模块纪律：实现类只允许注入对方 Service 接口或本模块端口，禁止引对方 Mapper / Entity。
 */
public interface AgentConfigService {

    /**
     * 装配 Agent 配置。
     *
     * 40903（未发布）由核心 A 在 {@code AgentInfoProvider.find()} 内校验，本方法拿到 null 即走占位逻辑。
     *
     * @param info   核心 A 的配置快照；null = 未接入，走占位配置
     * @param bundle 工具元数据。prepare 阶段传 {@code AgentMetaBundle.empty()}——该段在事务与行锁内
     *               不能等 IO；只有 streamTo 阶段才带真实结果
     * @param agentId 本次运行的 Agent id。核心 A 的 {@code AgentInfo} 不回传它（请求参数里
     *                本来就有），但 Python 侧拿它当工具流水归属列，缺了插件/工作流必失败
     * @throws com.minicoze.server.common.exception.BusinessException 40401 模型配置不可用
     */
    AgentRuntimeContext.AgentConfig build(AgentInfo info, AgentMetaBundle bundle, Long agentId);

    /**
     * 装配<b>只够落库</b>的最小配置：不解密模型凭据。
     *
     * <p>专供 {@code prepare()} 使用。它跑在 {@code @Transactional(REQUIRES_NEW)} 且
     * 持有会话行锁（{@code SELECT ... FOR UPDATE}）的窗口内，
     * 而 {@link #build} 会走 {@code ModelConnectionProvider#get} ——
     * 那是「基础 D 查库 + AES 解密 apiKey」两跳 IO。在行锁内做这件事，
     * 等于把同会话的所有并发请求一起堵在路上。
     *
     * <p>prepare 阶段其实<b>不需要</b> baseUrl / apiKey：它只用 {@code versionId}
     * （落 {@code message.agent_version_id}）和 {@code modelId} / {@code modelName}
     * （落 {@code agent_trace.model_id / model_name}）。后两个都能从 {@link AgentInfo}
     * 直接拿到，无需解密。
     *
     * <p>真正的 {@code baseUrl} / {@code apiKey} 由 {@code streamTo} 阶段的
     * {@link #buildContext} 解析——那里已经不在事务内，慢一点只是慢一点。
     *
     * @param info    Agent 配置快照；null 时返回带 agentId 的空配置
     * @param agentId 本次运行的 Agent id（Python 拿它当工具流水归属列，必须带）
     */
    AgentRuntimeContext.AgentConfig buildForTrace(AgentInfo info, Long agentId);

    /**
     * 取历史对话轮数上限。{@code 1 轮 = 2 条消息}（USER + ASSISTANT），返回 5 表示最多带 10 条。
     *
     * 单独成方法而非塞进 build：截断条数要先知道轮数才能查历史，顺序上必须在查历史之前。
     *
     * @param info 核心 A 的配置快照；null = 未接入
     * @return 未接入或字段未配置时返回默认值，不返回 null
     */
    int historyTurns(AgentInfo info);

    /**
     * 装配完整上下文（历史消息 + 本轮输入），内部三路并行拉取工具元数据。
     *
     * 不要在事务内调用——本方法会等对端返回，事务内等 IO 等于持锁等 IO。
     *
     * @param info           核心 A 的配置快照；null 时不出工具
     * @param history        历史消息（已按轮数截好）；可空
     * @param content        本轮用户输入
     * @param variables      透传变量；可空
     * @param conversationId 业务会话 ID，透传给 Python 供知识库检索写 retrieve_trace；可空。
     *                       声明为 Long：前端入参因 JS 精度用 String，服务端内部链路统一用数值
     * @param userMessageId  本轮 user 消息 id，透传给 Python 供工具调用
     *                       回填 plugin_invocation / workflow_run 的 message_id；可空。
     *                       是 user 不是 assistant：工具流水要回答「哪一轮提问触发了它」。
     *                       只透传不落库：落库是核心 F/C 的事。
     * @param agentId        本次运行的 Agent id，见 {@link #build}。外部链路的会话维度为空，
     *                       但 Agent 维度必须有——工具流水按它归属
     */
    AgentRuntimeContext buildContext(AgentInfo info,
                                     java.util.List<AgentRuntimeContext.AgentMessage> history,
                                     String content,
                                     java.util.Map<String, Object> variables,
                                     Long conversationId,
                                     Long userMessageId,
                                     Long agentId);
}