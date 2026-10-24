package com.minicoze.server.conversation.service.impl;

import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.model.AgentRuntimeContext;
import com.minicoze.server.conversation.service.AgentConfigService;
import com.minicoze.server.conversation.service.AgentVersionProvider;
import com.minicoze.server.conversation.service.ModelConnectionProvider;
import com.minicoze.server.security.TraceIdContext;

 /**
 * {@link AgentConfigService} 实现。
 *
 * ⚠️ 当前是占位实现：核心 A（Agent 持久层）与核心 D（模型配置）尚未提供，
 * 故模型连接信息取不到。两个占位契约（{@link AgentVersionProvider} 归核心 A、
 * {@link ModelConnectionProvider} 归核心 D）对方一实现就自动生效，
 * 本类与调用方都不必改。
 */
@Service
public class AgentConfigServiceImpl implements AgentConfigService {

    private static final Logger log = LoggerFactory.getLogger(AgentConfigServiceImpl.class);

    /**
     * 历史对话轮数的默认值（核心 A 未接入 / history_turns 未配置时用）。
     *
     * 🔴 <b>取 10 是为了保持改动前的行为不变</b>：
     * 改动前 {@code historyOf} 硬编码查 20 条消息 = 10 轮。
     * 换了默认值就等于悄悄改了线上行为。
     */
    private static final int DEFAULT_HISTORY_TURNS = 10;

    /**
     * 历史轮数的上限，防止配置写错把整个会话历史塞进 prompt。
     *
     * 🔴 上限按「条数」算：100 轮 = 200 条消息，按每条几百字算
     * 大约几万 token——已经超出多数模型的舒适区，再多就是纯烧钱。
     */
    private static final int MAX_HISTORY_TURNS = 100;

     /**
     * Agent 版本信息（核心 A 实现）—— 取 agent_version.model_config_id。
     *
     * 🔴 用 {@link ObjectProvider} 而非直接注入：对方还没实现时，
     * 直接注入会因找不到 Bean 导致整个应用启动失败。
     */
    private final ObjectProvider<AgentVersionProvider> agentVersionProvider;

     /**
     * 模型连接信息（核心 D 实现）—— 取 baseUrl / apiKey / modelName。
     */
    private final ObjectProvider<ModelConnectionProvider> modelConnectionProvider;

    public AgentConfigServiceImpl(ObjectProvider<AgentVersionProvider> agentVersionProvider,
                                  ObjectProvider<ModelConnectionProvider> modelConnectionProvider) {
        this.agentVersionProvider = agentVersionProvider;
        this.modelConnectionProvider = modelConnectionProvider;
    }

    @Override
    public AgentRuntimeContext.AgentConfig build(Long agentId, boolean isPreview) {
        // 🔴 占位期无法判断发布状态，先放行并 WARN；
        //    接入核心 A 后：取 publishedVersionId，为 null → 40903（isPreview 取 draft 绕过）
        if (!isPreview) {
            log.info("[agent-config] 占位实现跳过发布校验（核心 A 未接入）agentId={} traceId={}",
                    agentId, TraceIdContext.get());
        }

        // 🔴 模型连接信息按 Agent 动态取，不再用固定配置项：
        //    不同 Agent 可挂不同服务商（百炼 / DeepSeek / Kimi…），
        //    base_url 与 api_key 都由核心 D 的 model_config 决定。
        ResolvedModel resolved = resolveConnection(agentId, isPreview);
        ModelConnectionProvider.ModelConnection conn = resolved.conn();

        return new AgentRuntimeContext.AgentConfig(
                agentId,
                null,                       // versionId：接入核心 A 后填
                // modelId = model_config.id。落 agent_trace.model_id 用它，
                // 之前恒为 null 导致链路表查不出「这次用的是哪个模型」。
                resolved.modelConfigId(),
                conn == null ? null : conn.modelName(),
                conn == null ? null : conn.baseUrl(),
                conn == null ? null : conn.apiKey(),
                "",                          // systemPrompt：接入核心 A 后填
                0.7,
                // 🔴 推理模型的思考 token 也占 max_tokens 配额，
                //    4096 在长推理时可能把答案截断（finish_reason=length）。
                //    8192 留足余量。
                8192,
                buildExtra(agentId));
    }

    @Override
    public int historyTurns(Long agentId, boolean isPreview) {
        AgentVersionProvider versionProvider = agentVersionProvider.getIfAvailable();
        if (versionProvider == null) {
            // 核心 A 未接入 → 用默认值（保持改动前的行为）
            log.info("[agent-config] 核心 A 未接入，历史轮数用默认值 {} agentId={}",
                    DEFAULT_HISTORY_TURNS, agentId);
            return DEFAULT_HISTORY_TURNS;
        }

        Integer turns = versionProvider.findHistoryTurns(agentId, isPreview);
        if (turns == null) {
            // 🔴 null 的语义是「字段未配置」，不是「不带历史」。
            //    核心 A 的 agent_version 表加了 history_turns 列，但老行可能是 NULL。
            log.info("[agent-config] history_turns 未配置，用默认值 {} agentId={}",
                    DEFAULT_HISTORY_TURNS, agentId);
            return DEFAULT_HISTORY_TURNS;
        }

        if (turns < 0) {
            // 脏数据：负数轮数没有意义。当成「未配置」用默认值，
            // 不能直接当 0（0 = 明确不带历史，会让多轮对话能力凭空消失）
            log.warn("[agent-config] history_turns 非法（负数），用默认值 {} agentId={} raw={}",
                    DEFAULT_HISTORY_TURNS, agentId, turns);
            return DEFAULT_HISTORY_TURNS;
        }

        if (turns > MAX_HISTORY_TURNS) {
            // 配置写大了。截到上限而不是照单全收——
            // 一条脏配置能把整个会话历史塞进 prompt，直接烧掉几万 token。
            log.warn("[agent-config] history_turns 超过上限，截断到 {} agentId={} raw={}",
                    MAX_HISTORY_TURNS, agentId, turns);
            return MAX_HISTORY_TURNS;
        }

        // 0 是合法值：明确表示「不带历史」
        return turns;
    }

    /**
     * 模型连接解析结果。
     *
     * @param modelConfigId model_config.id（= AgentConfig.modelId）
     * @param conn          连接信息；拿不到时为 null（占位状态）
     */
    private record ResolvedModel(Long modelConfigId,
                                 ModelConnectionProvider.ModelConnection conn) {
    }

     /**
     * 取模型连接信息。
     *
     * 🔴 三种「拿不到」要分清，处理方式不同：
     *
     * 核心 A 未接入 → 返回 null，Python 报「模型服务地址未配置」；
       * 这是「还没接」的占位状态；
     * 核心 D 未接入 → 同上，返回 null；
     * 模型不可用（Provider 说了没有这个模型 / 已停用 / 已软删）
     *       → 抛 40401，因为这是明确的业务错误，
       * 静默降级成「没配置」会让人排查时找错方向。
     *
     */
    private ResolvedModel resolveConnection(Long agentId, boolean isPreview) {
        // 🔴 核心 A 未接入 → 拿不到 model_config_id → 空连接（占位状态）
        AgentVersionProvider versionProvider = agentVersionProvider.getIfAvailable();
        if (versionProvider == null) {
            log.info("[agent-config] 核心 A 未接入，跳过模型配置装配 agentId={}", agentId);
            return new ResolvedModel(null, null);
        }

        Long modelConfigId = versionProvider.findModelConfigId(agentId, isPreview);
        if (modelConfigId == null) {
            // 草稿态的 model_config_id 可空（文档：草稿可空，发布时必填）
            log.info("[agent-config] 该 Agent 版本未关联模型配置 agentId={}", agentId);
            return new ResolvedModel(null, null);
        }

        // 🔴 核心 D 未接入 → 空连接（占位状态）
        ModelConnectionProvider provider = modelConnectionProvider.getIfAvailable();
        if (provider == null) {
            log.info("[model-connection] 核心 D 未接入，返回空连接 agentId={}", agentId);
            return new ResolvedModel(modelConfigId, null);
        }

        ModelConnectionProvider.ModelConnection conn = provider.get(modelConfigId);
        if (conn == null) {
            // 模型不存在 / 已停用 / 已软删 —— 明确的业务错误，不能静默降级
            log.warn("[model-connection] 模型不可用 modelConfigId={} agentId={}",
                    modelConfigId, agentId);
            throw new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND,
                    "模型配置不存在或已停用: " + modelConfigId);
        }
        return new ResolvedModel(modelConfigId, conn);
    }

     /**
     * 组装 extra 透传字段。
     *
     * 🔴 knowledgeEnabled 决定 Python 侧是否给模型暴露知识库检索工具——
     * 不暴露是因为简单寒暄也去检索 = 每次都花钱的向量库调用 + 一轮模型往返。
     *
     * ⚠️ 当前恒为 false：核心 A 的绑定表（kb_agent_binding）未落地，
     * 接入后查绑定表，非空才置 true 并带上 kbIds。
     */
    private Map<String, Object> buildExtra(Long agentId) {
        Map<String, Object> extra = new java.util.LinkedHashMap<>();
        // TODO 核心 A 接入后：查 kb_agent_binding，非空时 extra.put("kbIds", ids)
        extra.put("knowledgeEnabled", false);
        return extra;
    }

    /**
     * 组装可用工具清单。
     *
     * 🔴 **工具的绑定关系归核心 A**（agent_plugin_binding / agent_workflow_binding），
     * 工具元数据归核心 F（plugin_tool.parameters）与核心 C（workflow）。
     * 核心 E 只做编排，不建表、不查队友的表。
     *
     * ⚠️ 当前恒为空：核心 A 的绑定表未落地，模型看不到任何工具。
     */
    private List<AgentRuntimeContext.AgentTool> buildTools(Long agentId) {
        // TODO 核心 A 接入后：查绑定表 → 调核心 F/C 的元数据接口 → 组装 AgentTool
        //      工作流工具必须带 refId（workflow.id）：工具名后缀只是 code，
        //      核心 C 的 /api/workflows/run 要的是 id，按 code 查不到。
        return List.of();
    }

    @Override
    public AgentRuntimeContext buildContext(Long agentId, boolean isPreview,
                                            List<AgentRuntimeContext.AgentMessage> history,
                                            String content,
                                            Map<String, Object> variables,
                                            Long conversationId) {
        java.util.List<AgentRuntimeContext.AgentMessage> messages = new java.util.ArrayList<>();
        if (history != null) {
            messages.addAll(history);
        }
        messages.add(new AgentRuntimeContext.AgentMessage("USER", content, null));

        // 🔴 traceId 不进报文体，只放日志兜底；HTTP 头会自动带 X-Trace-Id
        String traceId = TraceIdContext.get();
        return new AgentRuntimeContext(
                build(agentId, isPreview),
                messages,
                buildTools(agentId),
                variables == null ? Map.of() : variables,
                conversationId,
                traceId);
    }
}
