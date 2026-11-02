package com.minicoze.server.conversation.service.adapter;

import org.springframework.stereotype.Component;

import com.minicoze.server.agent.service.AgentService;
import com.minicoze.server.agent.vo.AgentRuntimeConfigVO;
import com.minicoze.server.common.exception.agent.AgentInfo;
import com.minicoze.server.conversation.service.AgentInfoProvider;

/**
 * {@link AgentInfoProvider} 实现：把核心 A 的
 * {@code AgentService#getRuntimeConfig} 返回值映射成本模块的 {@link AgentInfo}。
 *
 * <p>🔴 <b>本类补的是一个真实断点</b>：合并核心 A（g-jiayuan）后，对话链路一直
 * 拿不到真实的 Agent 配置——{@code AgentInfoProvider} 全仓没有任何实现，
 * 唯一提供方 {@code DevLlmConfig#devAgentInfoProvider} 挂在
 * {@code minicoze.dev.llm.enabled=true} 这个**必须保持 false** 的开关下。
 * 结果就是 {@code AgentConfigServiceImpl#build} 每次都走 {@code info == null} 分支，
 * 打印「核心 A 未接入，返回空配置」，模型连接信息全靠占位，
 * Agent 的系统提示词、模型、历史轮数、三路绑定**全部下发不了**。
 * 测试跑绿也发现不了——因为走的是同一条空分支。
 *
 * <p><b>只做类型转换，不加业务判断</b>：
 * <ul>
 *   <li>id 类字段 A 侧以 String 出参（浏览器口径），本模块契约为 Long，这里转；</li>
 *   <li>BigDecimal → Double：{@code AgentInfo} 是 Double，转换精度足够（temperature/topP 都是 0~2 的小数）；</li>
 *   <li>40400 / 40903 由核心 A 在 {@code getRuntimeConfig} 内部抛，本类不重复判，
 *       也不吞异常改成返回 null——「Agent 还没发布」必须让调用方看到，不能带空配置继续跑。</li>
 * </ul>
 *
 * <p><b>不做归属校验</b>：{@code getRuntimeConfig} 刻意不收 userId A 侧只按 id 查。
 * Web 主链路用户操作的是自己的 Agent；外部 SDK 链路的越权校验由核心 E 拿
 * {@code AgentInfo#createdBy} 与 X-User-Id 比对，不在这里做。
 *
 * <p>全项目里只有 {@code adapter/} 下的类允许 import 队友模块。核心 A 改方法名或
 * 返回类型只影响本文件，{@code AgentConfigServiceImpl} 一行不用动。
 */
@Component
public class AgentInfoAdapter implements AgentInfoProvider {

    private final AgentService agentService;

    public AgentInfoAdapter(AgentService agentService) {
        this.agentService = agentService;
    }

    @Override
    public AgentInfo find(Long agentId, boolean isPreview) {
        AgentRuntimeConfigVO config = agentService.getRuntimeConfig(agentId, isPreview);
        if (config == null) {
            return null;
        }
        return new AgentInfo(
                parseId(config.versionId()),
                config.systemPrompt(),
                parseId(config.modelConfigId()),
                config.modelProvider(),
                config.modelName(),
                toDouble(config.temperature()),
                toDouble(config.topP()),
                config.maxTokens(),
                // null = 未配置（走核心 E 默认 10 轮）；0 = 明确不带历史。
                // 两条语义不同，绝不能把 null 兜成 0
                config.historyTurns(),
                config.workflows(),
                config.kbs(),
                config.plugins(),
                // 🔴 createdBy 是 agent 表的列，外部 SDK 链路靠它做越权校验。
                //    注意它在 VO 里排第 2 位（agentId 之后），不在末尾——
                //    别照「放末尾」的旧印象去找。本类用的是访问器（config.createdBy()），
                //    按名取值，所以 A 侧以后改字段顺序也不会串位。
                resolveCreatedBy(config));
    }

    /**
     * 取 Agent 归属用户（{@code agent.created_by}）。
     *
     * <p>📌 2026-10-29 核心 A 于 {@code 39abfd8} 把 {@code createdBy} 补进了
     * {@code AgentRuntimeConfigVO}，本方法从之前的恒返 null 改为真实读取。
     *
     * <p><b>这条链路是 SDK 越权校验的唯一起点</b>：
     * <pre>
     * agent.created_by → 本方法 → AgentInfo#createdBy
     *   → ApiChatServiceImpl#checkOwnership 与 api_key 反查出的 userId 比对
     *   → 不一致返 40300
     * </pre>
     * 之前恒返 null 时 {@code checkOwnership} 恒走放行分支，
     * <b>拿到任一 api_key 就能跑别人的 Agent</b>。
     *
     * <p>仍接受 null：{@code created_by} 列本身可空，且 A 侧用
     * {@code stringValue()} 转换（null → null）。此时调用方按约定跳过校验而非全盘拒绝
     * ——上游少一个字段不该放大成所有请求不可用。但「A 没给字段」与「字段值为 null」
     * 现在是两件不同的事，前者已经不存在了。
     */
    private Long resolveCreatedBy(AgentRuntimeConfigVO config) {
        return parseId(config.createdBy());
    }

    /** String → Long；null / 空串 / 非法值一律 null（契约上都是「未配置」） */
    private static Long parseId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException ex) {
            // 不静默当成 0：0 会变成「指向一个不存在的配置」
            return null;
        }
    }

    private static Double toDouble(java.math.BigDecimal value) {
        return value == null ? null : value.doubleValue();
    }
}