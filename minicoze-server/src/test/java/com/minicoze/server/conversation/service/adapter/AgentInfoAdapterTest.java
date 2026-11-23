package com.minicoze.server.conversation.service.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.minicoze.server.agent.service.AgentService;
import com.minicoze.server.agent.vo.AgentRuntimeConfigVO;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.model.agent.AgentInfo;

/**
 * {@link AgentInfoAdapter} 单测：只验「跨模块翻译」这一段，不起 Spring 容器。
 *
 * 为什么必须单独测这个类：它是本轮新加的、专门补「{@code AgentInfoProvider}
 * 全仓无实现 → 配置全下发不了」这个静默降级断点的。而静默降级的特点就是
 * 错了也不报——所以这里刻意不写 {@code assertNotNull} 了事，每个字段都断言具体值。
 *
 * 重点防三类真实会发生的回归：
 *
 * - id 静默变 null：A 侧 id 以 String 出参，{@code parseId} 遇到非法值返回 null
 *    而不抛。若 A 改成返回带前缀的串（如 {@code "ag_123"}），模型连接会静默为空，
 *   - 对话照跑但带走默认模型——不报错，比报错更难查。
 * - record 按位置传参串位：{@code AgentInfo} 13 个字段、
 *    {@code AgentRuntimeConfigVO} 也是 13 个，其中 {@code versionId} 与
 *    {@code modelConfigId} 是相邻的同类型（String→Long）。
 *   - 将来谁在中间插一个同类型字段，编译能过、数据错位、测试若只断言非空则照样绿。
 *   - 故专门有一条「错位护栏」用例。
 * - 异常被吞成 null：A 侧 40400（Agent 不存在）/40903（未发布）必须让调用方
 *    看到，绝不能带空配置继续跑。
 *
 */
@ExtendWith(MockitoExtension.class)
class AgentInfoAdapterTest {

    private static final Long AGENT_ID = 2029L;

    @Mock
    private AgentService agentService;

    @InjectMocks
    private AgentInfoAdapter adapter;

    /**
     * 按 A 侧契约字段顺序造一个「全都配齐」的 VO：
     *  agentId, createdBy, versionId, systemPrompt, modelConfigId, modelProvider,
     *  modelName, temperature, topP, maxTokens, historyTurns, workflows, kbs, plugins
     *
     * 注意 {@code createdBy} 在第 2 位（agentId 之后），不在末尾。
     * 这是核心 A 于 39abfd8 加字段时选的插入位置——恰恰插进了
     * {@code agentId} / {@code versionId} / {@code systemPrompt} 三个 String 中间，
     * 是 record 按位置传参最危险的形态：类型全兼容，串位后编译器一声不响。
     * 本类所有构造点都必须按这个顺序写，写错了靠下面每条断言逐个字段抓。
     */
    private static AgentRuntimeConfigVO fullConfig() {
        return new AgentRuntimeConfigVO(
                "2029",
                "8888",                     // createdBy：Agent 归属用户
                "3001",
                "你是 MiniCoze 助手",
                "4001",
                "deepseek",
                "deepseek-chat",
                new BigDecimal("0.35"),
                new BigDecimal("0.85"),
                4096,
                7,
                // 必须传非 null 的真实值：这条用例号称「全字段逐个断言」，
                // 之前用 14 参旧构造器把 toolCallLimit 静默填成 null，
                // 于是「适配器忘了透传 toolCallLimit」这种缺陷测不出来。
                5,
                List.of(601L, 602L),
                List.of(701L),
                List.of(501L),
                "2122324529656360962");    // visionConfigId：视觉模型配置
    }

    @Test
    @DisplayName("全字段映射：逐个断言具体值，不能只断言非空")
    void mapsEveryFieldWithExactValue() {
        when(agentService.getRuntimeConfig(AGENT_ID, false)).thenReturn(fullConfig());

        AgentInfo info = adapter.find(AGENT_ID, false);

        assertNotNull(info, "A 侧返回了配置，适配器不该给 null");
        // ---- id 类：String → Long ----
        assertEquals(3001L, info.versionId());
        assertEquals(4001L, info.modelConfigId(), "modelConfigId 决定走哪个模型连接，串了就是调错模型");
        // ---- 文案与模型标识 ----
        assertEquals("你是 MiniCoze 助手", info.systemPrompt());
        assertEquals("deepseek", info.modelProvider());
        assertEquals("deepseek-chat", info.modelName());
        // ---- 采样参数：BigDecimal → Double，断言数值而非「非空」 ----
        assertEquals(0.35d, info.temperature(), 1e-9, "temperature 转换精度不足会改变生成行为");
        assertEquals(0.85d, info.topP(), 1e-9);
        assertEquals(4096, info.maxTokens());
        // ---- 历史轮数：7 轮，不是 14、也不是 null ----
        assertEquals(7, info.historyTurns());
        // ---- 工具轮数上限与视觉配置 ----
        // 这两个字段此前没有任何断言：AgentInfoAdapter 里写成 null 也全绿。
        // 工具轮数直接决定 ReAct 会不会被提前掐断，视觉配置决定图片是否被理解，
        // 两者都不能靠「非空」草草了事，必须断言具体值。
        assertEquals(5, info.toolCallLimit(),
                "toolCallLimit 没透传：Agent 配的上限会静默退回默认 3 轮");
        assertEquals("2122324529656360962", info.visionConfigId(),
                "visionConfigId 没透传：图片永远不会走视觉模型");
        // ---- 三类绑定：顺序与内容都要一致 ----
        assertEquals(List.of(601L, 602L), info.workflows());
        assertEquals(List.of(701L), info.kbs());
        assertEquals(List.of(501L), info.plugins());
        // ---- 归属：SDK 越权校验靠它 ----
        assertEquals(8888L, info.createdBy());
    }

    @Test
    @DisplayName("错位护栏：相邻同类型字段不许串位（provider / modelName / 两个 id）")
    void adjacentSameTypedFieldsDoNotShift() {
        // 刻意让「相邻且同类型」的两组字段一个有值一个为空：
        //   modelConfigId 有值 + versionId 为空（都是 String→Long）
        //   modelProvider 为空 + modelName 有值（都是 String）
        // 一旦有人按位置插入字段导致串位，这四条的断言会立刻互相打脸。
        AgentRuntimeConfigVO shifted = new AgentRuntimeConfigVO(
                "2029",
                null,                       // createdBy 空
                null,                       // versionId 空
                "sys",
                "4001",                     // modelConfigId 有值
                null,                       // modelProvider 空
                "qwen-plus",                // modelName 有值
                null,
                null,
                null,
                null,
                List.of(),
                List.of(),
                List.of());
        when(agentService.getRuntimeConfig(AGENT_ID, true)).thenReturn(shifted);

        AgentInfo info = adapter.find(AGENT_ID, true);

        assertNull(info.versionId(), "versionId 源字段为空，必须映射成 null");
        assertEquals(4001L, info.modelConfigId(), "modelConfigId 必须拿到自己的值，不能串成 versionId");
        assertNull(info.modelProvider(), "modelProvider 源字段为空，不能串成 modelName");
        assertEquals("qwen-plus", info.modelName(), "modelName 必须拿到自己的值");
    }

    @Test
    @DisplayName("historyTurns 的 null 与 0 语义不同：null 不许被兜成 0")
    void historyTurnsNullVsZeroKeptDistinct() {
        // null = 未配置（核心 E 走默认 10 轮）；0 = 明确不带历史。
        // 兜成 0 会让「没配」的 Agent 突然变成无记忆。
        when(agentService.getRuntimeConfig(AGENT_ID, false)).thenReturn(fullConfig());
        assertEquals(7, adapter.find(AGENT_ID, false).historyTurns());

        AgentRuntimeConfigVO noTurns = new AgentRuntimeConfigVO(
                "2029", "8888", "3001", "sys", "4001", "deepseek", "deepseek-chat",
                null, null, 4096, null,
                List.of(), List.of(), List.of());
        when(agentService.getRuntimeConfig(AGENT_ID, true)).thenReturn(noTurns);
        assertNull(adapter.find(AGENT_ID, true).historyTurns(),
                "null 必须原样保留，兜成 0 会把「未配置」变成「不带历史」");

        AgentRuntimeConfigVO zeroTurns = new AgentRuntimeConfigVO(
                "2029", "8888", "3001", "sys", "4001", "deepseek", "deepseek-chat",
                null, null, 4096, 0,
                List.of(), List.of(), List.of());
        when(agentService.getRuntimeConfig(AGENT_ID, true)).thenReturn(zeroTurns);
        assertEquals(0, adapter.find(AGENT_ID, true).historyTurns());
    }

    @Test
    @DisplayName("id 是 null / 空串 / 非数字：一律 null，且不抛异常")
    void invalidIdsBecomeNullWithoutThrowing() {
        // 锁住当前降级语义：A 侧若改成 "ag_123" 这类带前缀出参，
        // 这里不会炸，但模型连接会静默为空——所以要显式测住「静默」这个事实。
        AgentRuntimeConfigVO bad = new AgentRuntimeConfigVO(
                "2029",
                "8888",                     // createdBy
                "ag_3001",                  // versionId：非数字
                "sys",
                "   ",                      // modelConfigId：全空白
                "deepseek", "deepseek-chat",
                null, null, null, null,
                List.of(), List.of(), List.of());
        when(agentService.getRuntimeConfig(AGENT_ID, false)).thenReturn(bad);

        AgentInfo info = adapter.find(AGENT_ID, false);

        assertNull(info.versionId(), "非数字 id 不能猜成别的数，只能 null");
        assertNull(info.modelConfigId(), "空白 id 不能当 0 处理（0 会指向不存在的配置）");

        // null 入参同样不抛
        AgentRuntimeConfigVO nullIds = new AgentRuntimeConfigVO(
                "2029", "8888", null, "sys", null, "deepseek", "deepseek-chat",
                null, null, null, null,
                List.of(), List.of(), List.of());
        when(agentService.getRuntimeConfig(AGENT_ID, true)).thenReturn(nullIds);
        AgentInfo info2 = adapter.find(AGENT_ID, true);
        assertNull(info2.versionId());
        assertNull(info2.modelConfigId());
    }

    @Test
    @DisplayName("A 侧返回 null：适配器返回 null，交给装配侧记 warn 降级")
    void nullConfigReturnsNull() {
        when(agentService.getRuntimeConfig(AGENT_ID, false)).thenReturn(null);

        assertNull(adapter.find(AGENT_ID, false));
    }

    @Test
    @DisplayName("40400 / 40903 必须透传，不能被吞成 null 带空配置继续跑")
    void businessExceptionPropagates() {
        // 「Agent 不存在」和「Agent 还没发布」都不该静默降级成空配置：
        // 空配置能跑起来，用户会看到一个「能回答但什么设定都不生效」的 Agent，
        // 比直接报错难查一百倍。
        BusinessException notFound = new BusinessException(40400, "Agent 不存在");
        when(agentService.getRuntimeConfig(AGENT_ID, false)).thenThrow(notFound);

        BusinessException thrown = assertThrows(BusinessException.class,
                () -> adapter.find(AGENT_ID, false));
        assertSame(notFound, thrown, "同一个异常对象必须原样抛出");

        BusinessException unpublished = new BusinessException(40903, "Agent 未发布");
        when(agentService.getRuntimeConfig(AGENT_ID, true)).thenThrow(unpublished);
        assertThrows(BusinessException.class, () -> adapter.find(AGENT_ID, true));
    }

    @Test
    @DisplayName("createdBy 必须映射出真实归属：SDK 越权校验的唯一数据源")
    void createdByMapsRealOwner() {
        // 本条原为「故意断言缺陷」的用例（当时 A 侧契约不带 createdBy，
        //    适配器只能返 null，checkOwnership 恒走放行分支，等于拿到任一 api_key
        //    就能跑别人的 Agent）。核心 A 于 39abfd8 补了该字段后本用例如预期变红，
        //    现改为校验真实值——这正是「故意断言缺陷」的用法：缺陷修好就自动报警。
        when(agentService.getRuntimeConfig(AGENT_ID, false)).thenReturn(fullConfig());

        AgentInfo info = adapter.find(AGENT_ID, false);

        // 断言「值」而非「非 null」：返 null 才是安全缺口，但返错用户同样是越权
        assertEquals(8888L, info.createdBy(),
                "createdBy 必须等于 A 侧 agent.created_by；"
                        + "返 null 会让 checkOwnership 跳过校验，返错人则校验方向反了");
    }

    @Test
    @DisplayName("createdBy 合法为 null（该列可空）：不抛异常，交由调用方跳过校验")
    void createdByNullIsTolerated() {
        // created_by 列本身可空，A 侧 stringValue(null) 也返回 null。
        // 这与「A 不给字段」是两件不同的事：后者已不存在（字段已加），
        // 前者是真有可能的数据状态，不能因此把整条链路判死。
        AgentRuntimeConfigVO noOwner = new AgentRuntimeConfigVO(
                "2029", null, "3001", "sys", "4001", "deepseek", "deepseek-chat",
                null, null, 4096, null,
                List.of(), List.of(), List.of());
        when(agentService.getRuntimeConfig(AGENT_ID, false)).thenReturn(noOwner);

        AgentInfo info = adapter.find(AGENT_ID, false);

        assertNull(info.createdBy());
        assertEquals(3001L, info.versionId(), "createdBy 为 null 不能连累其他字段映射");
    }
}
