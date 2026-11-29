package com.minicoze.server.common.model;
import java.util.List;
import java.util.Map;

/**
 * Java → Python 的请求体（跨进程契约）。
 *
 * 冻结契约，双方不得单方面改字段。Python 侧对应 minicoze-ai/app/agent/schema.py，
 * 两端字段名必须完全一致。
 *
 * 不要加 traceId 字段：trace_id 走 HTTP 头 X-Trace-Id，
 * 报文体可能整体落库（含用户输入），放头里不污染业务数据。
 *
 * @param conversationId 业务会话 ID（BIGINT 雪花）。检索时进 body 写
 *                       retrieve_trace.conversation_id（对账用），
 *                       trace_id 走 HTTP 头（排查用），双通道各干各的。
 *                       线上形态是字符串（JacksonConfig 的 Long→String 规则）。
 * @param traceId        本次链路 id，仅作日志兜底，正常走 HTTP 头
 * @param userMessageId  本轮 user 消息 id（{@code message.id}，role=USER），不是 assistant
 *                       占位消息：后者只在本进程内用，出进程没意义，而工具流水要回答的是
 *                       「用户问了什么导致这次调用」。Python 只透传不解释，用于填充
 *                       plugin_invocation / workflow_run 的 message_id，历史回放才有锚点。
 *                       放末尾是硬要求：record 按位置传参，插中间会让调用点静默串位。
 */
public record AgentRuntimeContext(
        AgentConfig agentConfig,
        List<AgentMessage> messages,
        List<AgentTool> tools,
        Map<String, Object> variables,
        Long conversationId,
        String traceId,
        Long userMessageId) {

    /**
     * Agent 配置。
     *
     * 字段顺序与 Python 侧 schema.py 的 AgentConfig 逐字对应，
     * 加字段时两端必须同一次提交一起改。
     *
     * @param modelName    实际调用模型标识，如 qwen-plus / deepseek-chat
     * @param baseUrl      OpenAI 兼容端点（不含 /chat/completions）。
     *                     由 Agent 配置动态下发——不同 Agent 可挂不同服务商
     * @param apiKey       上游 API Key 明文（基础 D 解密后给出）。
     *                     内部契约字段，禁止进出参 / 日志，落库只记 model_config.id
     * @param topP         核采样阈值。与 temperature 同级，不做进 extra——
     *                     extra 是 Map，类型不安全，且语义上是「其余透传参数」。
     *                     null 表示不传，由上游用默认值
     * @param modelProvider 模型供应商标识（如 deepseek / bailian）。仅作展示
     *                     与排障，不参与调用
     * @param extra        其余透传参数（如 knowledgeEnabled / kbIds / kbInfos）
     */
    public record AgentConfig(
            Long agentId,
            Long versionId,
            Long modelId,
            String modelName,
            String baseUrl,
            String apiKey,
            String systemPrompt,
            Double temperature,
            Double topP,
            Integer maxTokens,
            String modelProvider,
            Map<String, Object> extra,
            /**
             * 接入协议：openai / anthropic。null 按 openai 处理（历史数据）。
             *
             * 放末尾的理由与 AgentInfo#createdBy 一致：record 按位置传参，
             * 插中间若类型兼容编译器拦不住，会静默串位。
             */
            String protocol) {
    }

    /**
     * 一条消息。
     *
     * @param content 已聚合的完整文本。传的是完整历史，不是增量
     * @param name    工具消息时为工具名，可空
     */
    public record AgentMessage(String role, String content, String name) {
    }

    /**
     * 一个可用工具。
     *
     * 由 Java 组装后传入，Python 不查绑定表——可脱库单测。
     *
     * 工具名编码：插件 plugin.code__tool.code → 核心 F；
     * 工作流 __workflow__workflow.code → 核心 C。
     * 工作流用 code 而非版本 id：一期没有版本表，code 全局唯一（软删后仍占用）。
     *
     * @param refId 工具指向的业务主键。DB 层是 BIGINT，用 Long 承载。
     *              插件 = plugin.id（invoke 路径 {@code /tools/{pluginId}/{toolCode}/invoke}
     *              需要它，且无法从工具名推导）；
     *              工作流 = workflow.id（run 接口按 id 查，不按 code）。
     *              两类工具都必须带，缺了 Python 直接报错不猜。
     * @param pluginCode 插件工具的 plugin.code，仅插件填，工作流为 null。
     *              🔴 必须下发：工具名是 {@code plugin.code__tool.code} 两段拼接，
     *              而 Python 只能按分隔符反推 {@code tool.code}。若 pluginCode 缺失，
     *              只能盲切第一个 {@code __}，一旦命名形态变化就会切错，
     *              核心 F 按 (plugin_id, code) 查不到该工具 → 404，且这条失败
     *              连 plugin_invocation 都写不进去（异常早于 insert）。
     *              下发 pluginCode 后，Python 可以精确剥掉已知前缀，不依赖命名巧合。
     *
     *              注：V1.5.8 之后 plugin.code 与 tool.code 都不含 {@code __}，
     *              完整名形如 {@code weather__get_weather}，盲切与精确剥离结果一致。
     *              这个字段仍然保留 —— 数据库约束只能挡住新写入，挡不住
     *              其它没跑迁移的环境或历史数据，精确剥离是兜底。
     */
    public record AgentTool(String name, String description, Map<String, Object> parameters,
                             Long refId, String pluginCode, Integer workflowVersionNo) {
        public AgentTool(String name, String description, Map<String, Object> parameters,
                         Long refId, String pluginCode) {
            this(name, description, parameters, refId, pluginCode, null);
        }
    }
}
