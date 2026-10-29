package com.minicoze.server.conversation.service.adapter;

import org.springframework.stereotype.Component;

import com.minicoze.server.agent.service.AgentService;
import com.minicoze.server.agent.vo.AgentRuntimeConfigVO;
import com.minicoze.server.common.model.agent.AgentInfo;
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
                // A 侧不落回传 agentId（请求参数里本来就有），但 createdBy 是 agent 表的列，
                // 外部 SDK 链路靠它做越权校验
                resolveCreatedBy(config));
    }

    /**
     * 取 Agent 归属用户。
     *
     * <p>{@code AgentRuntimeConfigVO} 当前没有 createdBy 字段，运行配置契约里也不带它，
     * 所以这里返回 null —— 按 {@code AgentInfo#createdBy} 的注释约定，
     * null 表示「A 侧未提供」，外部 SDK 链路会跳过越权校验而不是全盘拒绝。
     * 等核心 A 在契约里补出该字段后，本方法改成读它即可，调用方不用动。
     */
    private Long resolveCreatedBy(AgentRuntimeConfigVO config) {
        return null;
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