package com.minicoze.server.common.model.agent;

import java.util.List;
import java.util.Map;

/**
 * 核心 A 到核心 E 的 Agent 配置快照。
 *
 * 这是跨模块数据契约：核心 A 生产，核心 E 消费。核心 E 拿到它之后
 * 不再查任何 Agent / 版本 / 绑定表。
 *
 * 绑定关系（workflows / kbs / plugins）只给 id 列表，元数据（name /
 * description / parameters）由核心 E 二次查询 C/F/B 补齐——元数据归属
 * 各自模块，核心 A 不越界持有。
 *
 * agentId 刻意不放进来：核心 E 的请求参数里本来就有，A 侧按它查，
 * 没必要回传。
 *
 * @param versionId     agent_version.id，落 message.agent_version_id
 * @param modelConfigId model_config.id，落 agent_trace.model_id
 * @param modelProvider 模型供应商标识（如 deepseek / bailian）。仅作展示与
 *                      排障，不参与调用；baseUrl / apiKey 仍由基础 D 按
 *                      modelConfigId 提供
 * @param modelName     Agent 配置的模型标识，如 qwen-plus。与基础 D 的
 *                      model_name 冲突时以本字段为准，因为 agent_trace
 *                      落的是这个值
 * @param historyTurns  上下文历史轮数。1 轮 = 一问一答 = 2 条消息。
 *                      null = 字段未配置（走核心 E 默认 10 轮），不是 0
 *                      （0 = 明确不带历史）
 * @param workflows     绑定的工作流 id（workflow.id），已过滤 enabled 且未软删
 * @param kbs           绑定的知识库 id，已过滤未软删
 * @param plugins       绑定的插件 id（plugin.id），已过滤 enabled 且未软删
 * @param createdBy     Agent 归属用户（agent.created_by）。该列本来就有，
 *                      创建 Agent 时写入当前用户，不是这次新加的。
 *                      外部 API / SDK 链路用它做越权校验：核心 D 从 api_key 反查出
 *                      userId 后放进 X-User-Id，核心 E 校验该值须与本字段一致，
 *                      不一致返 40300——否则拿到 api_key 就能跑别人的 Agent。
 *                      仍判 null 是因为契约上不能假设 A 一定读得到（本地 dev 通道
 *                      就没有 Agent 表）。此时跳过校验而非拒绝，避免无值即全盘不可用。
 *                      主链路（WEB_UI）不用本字段：用户操作的是自己的 Agent。
 *                      刻意放末尾：record 按位置传参，本期插中间会因类型不兼容
 *                      编译失败（能拦住）；但将来若有同类型字段就能静默串位，
 *                      放末尾是没有歧义的约定。
 * @param toolCallLimit Agent 级工具调用轮数上限；null 表示由对话链路使用默认值 3。
 * @param visionConfigId Agent 绑定的视觉模型配置 id（model_config.id）；null 表示未配置，
 *                       此时图片只落附件表、不做视觉理解。
 *                       刻意排在 createdBy 之前而不是之后：createdBy 必须留在末位
 *                       （见 AgentInfoContractTest），否则将来加同类型字段会静默串位。
 */
public record AgentInfo(
        Long versionId,
        String systemPrompt,
        Long modelConfigId,
        String modelProvider,
        String modelName,
        Double temperature,
        Double topP,
        Integer maxTokens,
        Integer historyTurns,
        List<Long> workflows,
        List<Long> kbs,
        List<Long> plugins,
        Integer toolCallLimit,
        List<Map<String, Object>> bindingSnapshots,
        String visionConfigId,
        Long createdBy) {
    /** 兼容未配置工具轮数的旧构造点；NULL 由下游统一回退到默认值。 */
    public AgentInfo(Long versionId, String systemPrompt, Long modelConfigId, String modelProvider,
                     String modelName, Double temperature, Double topP, Integer maxTokens,
                     Integer historyTurns, List<Long> workflows, List<Long> kbs,
                     List<Long> plugins, Long createdBy) {
        this(versionId, systemPrompt, modelConfigId, modelProvider, modelName, temperature, topP,
        maxTokens, historyTurns, workflows, kbs, plugins, null, List.of(), null, createdBy);
    }

    /** 兼容视觉模型接入前的完整构造点；绑定快照缺省为空。 */
    public AgentInfo(Long versionId, String systemPrompt, Long modelConfigId, String modelProvider,
                     String modelName, Double temperature, Double topP, Integer maxTokens,
                     Integer historyTurns, List<Long> workflows, List<Long> kbs,
                     List<Long> plugins, Integer toolCallLimit, String visionConfigId,
                     Long createdBy) {
        this(versionId, systemPrompt, modelConfigId, modelProvider, modelName, temperature, topP,
                maxTokens, historyTurns, workflows, kbs, plugins, toolCallLimit, List.of(),
                visionConfigId, createdBy);
    }

    /**
     * 解析视觉模型配置 id（VO 里是 String，内部统一 Long）。
     *
     * 非法值一律当「未配置」：视觉是增强能力，配置脏了不该让整轮对话起不来。
     */
    public Long visionConfigIdAsLong() {
        if (visionConfigId == null || visionConfigId.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(visionConfigId.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
