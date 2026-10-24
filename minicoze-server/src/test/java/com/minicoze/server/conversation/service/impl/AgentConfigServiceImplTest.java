package com.minicoze.server.conversation.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.conversation.service.AgentVersionProvider;
import com.minicoze.server.conversation.service.ModelConnectionProvider;

/**
 * {@link AgentConfigServiceImpl} 的模型连接信息装配测试。
 *
 * <p>🔴 <b>防的是「拿不到」的三种情况被混为一谈</b>：
 * <ol>
 *   <li>核心 A 未接入 → 空连接（占位状态，Python 报「地址未配置」）；</li>
 *   <li>核心 D 未接入 → 空连接（同上）；</li>
 *   <li><b>模型不可用</b>（不存在 / 已停用 / 已软删）→ <b>40401</b>。</li>
 * </ol>
 * 第三种若被静默降级成「没配置」，排查的人会找错方向。
 */
class AgentConfigServiceImplTest {

    /** 固定返回一个值的 ObjectProvider（null 表示「没有该 Bean」） */
    private static <T> ObjectProvider<T> providerOf(T value) {
        return new ObjectProvider<>() {
            @Override
            public T getObject(Object... args) {
                return value;
            }

            @Override
            public T getObject() {
                return value;
            }

            @Override
            public T getIfAvailable() {
                return value;
            }

            @Override
            public T getIfUnique() {
                return value;
            }
        };
    }

    /**
     * 造一个 {@link AgentVersionProvider}。
     *
     * <p>🔴 该接口有两个方法，**不是函数式接口**，不能用 lambda 写。
     */
    private static AgentVersionProvider versionOf(Long modelConfigId, Integer historyTurns) {
        return new AgentVersionProvider() {
            @Override
            public Long findModelConfigId(Long agentId, boolean isPreview) {
                return modelConfigId;
            }

            @Override
            public Integer findHistoryTurns(Long agentId, boolean isPreview) {
                return historyTurns;
            }
        };
    }

    @Test
    @DisplayName("核心 A 未接入：返回空连接，不抛异常（应用能正常启动）")
    void coreANotConnectedReturnsEmpty() {
        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf((AgentVersionProvider) null),
                providerOf((ModelConnectionProvider) null));

        var config = service.build(1001L, false);

        assertNull(config.baseUrl());
        assertNull(config.apiKey());
        assertNull(config.modelName());
    }

    @Test
    @DisplayName("核心 D 未接入：返回空连接，不抛异常")
    void coreDNotConnectedReturnsEmpty() {
        AgentVersionProvider version = versionOf(3L, null);
        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf(version),
                providerOf((ModelConnectionProvider) null));

        var config = service.build(1001L, false);

        assertNull(config.baseUrl());
        assertNull(config.apiKey());
    }

    @Test
    @DisplayName("草稿态未关联模型（model_config_id 为 null）：返回空连接")
    void draftWithoutModelReturnsEmpty() {
        AgentVersionProvider version = versionOf(null, null);
        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf(version),
                providerOf((ModelConnectionProvider) id -> null));

        var config = service.build(1001L, true);

        assertNull(config.baseUrl());
    }

    @Test
    @DisplayName("🔴 模型不可用（Provider 返回 null）：抛 40401，不静默降级")
    void unavailableModelThrows40401() {
        AgentVersionProvider version = versionOf(3L, null);
        ModelConnectionProvider provider = id -> null;   // 不存在 / 已停用 / 已软删
        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf(version), providerOf(provider));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.build(1001L, false));

        assertEquals(ErrorCode.MODEL_CONFIG_NOT_FOUND.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("3"),
                "错误信息应带上 modelConfigId：" + ex.getMessage());
    }

    @Test
    @DisplayName("🔴 模型可用：连接信息逐字带进 AgentConfig")
    void availableModelIsCarriedIntoConfig() {
        AgentVersionProvider version = versionOf(3L, null);
        ModelConnectionProvider provider =
                id -> new ModelConnectionProvider.ModelConnection(
                        "https://api.deepseek.com/v1", "deepseek-chat", "sk-test");
        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf(version), providerOf(provider));

        var config = service.build(1001L, false);

        assertEquals("https://api.deepseek.com/v1", config.baseUrl());
        assertEquals("deepseek-chat", config.modelName());
        assertEquals("sk-test", config.apiKey());
    }

    @Test
    @DisplayName("isPreview 要透传给核心 A（预览取草稿、正式取发布版）")
    void isPreviewIsPassedThrough() {
        boolean[] seen = new boolean[1];
        AgentVersionProvider version = new AgentVersionProvider() {
            @Override
            public Long findModelConfigId(Long agentId, boolean isPreview) {
                seen[0] = isPreview;
                return 3L;
            }

            @Override
            public Integer findHistoryTurns(Long agentId, boolean isPreview) {
                return null;
            }
        };
        // 用「模型可用」的 Provider，否则会先撞上 40401
        ModelConnectionProvider provider = id ->
                new ModelConnectionProvider.ModelConnection("http://x/v1", "m", "k");
        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf(version), providerOf(provider));

        service.build(1001L, true);
        assertTrue(seen[0], "isPreview=true 应透传给核心 A");

        service.build(1001L, false);
        assertEquals(false, seen[0], "isPreview=false 应透传给核心 A");
    }

    @Test
    @DisplayName("错误码 40401 的文案指向「模型配置」")
    void errorCodeIsModelConfigNotFound() {
        assertEquals(40401, ErrorCode.MODEL_CONFIG_NOT_FOUND.getCode());
        assertNotNull(ErrorCode.MODEL_CONFIG_NOT_FOUND.getMessage());
        assertTrue(ErrorCode.MODEL_CONFIG_NOT_FOUND.getMessage().contains("模型"),
                "错误信息应指向模型配置：" + ErrorCode.MODEL_CONFIG_NOT_FOUND.getMessage());
    }

    // ============================================================
    // 历史轮数（agent_version.history_turns）
    // ============================================================

    @Test
    @DisplayName("🔴 history_turns 直接决定上下文轮数")
    void historyTurnsComesFromProvider() {
        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf(versionOf(3L, 7)),
                providerOf((ModelConnectionProvider) null));

        assertEquals(7, service.historyTurns(1001L, false));
    }

    @Test
    @DisplayName("🔴 核心 A 未接入 → 用默认轮数（不返回 0，0 会关闭多轮能力）")
    void coreANotConnectedUsesDefaultTurns() {
        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf((AgentVersionProvider) null),
                providerOf((ModelConnectionProvider) null));

        assertEquals(10, service.historyTurns(1001L, false));
    }

    @Test
    @DisplayName("🔴 history_turns 未配置（null）→ 用默认轮数，不能当成 0")
    void nullTurnsMeansUnconfiguredNotZero() {
        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf(versionOf(3L, null)),
                providerOf((ModelConnectionProvider) null));

        assertEquals(10, service.historyTurns(1001L, false));
    }

    @Test
    @DisplayName("🔴 history_turns = 0 是合法值（明确表示不带历史）")
    void zeroTurnsIsValid() {
        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf(versionOf(3L, 0)),
                providerOf((ModelConnectionProvider) null));

        assertEquals(0, service.historyTurns(1001L, false));
    }

    @Test
    @DisplayName("🔴 history_turns 为负数（脏数据）→ 用默认轮数，不当成 0")
    void negativeTurnsFallsBackToDefault() {
        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf(versionOf(3L, -5)),
                providerOf((ModelConnectionProvider) null));

        assertEquals(10, service.historyTurns(1001L, false));
    }

    @Test
    @DisplayName("🔴 history_turns 超上限 → 截断，防止一条脏配置塞爆 prompt")
    void excessiveTurnsIsCapped() {
        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf(versionOf(3L, 9999)),
                providerOf((ModelConnectionProvider) null));

        assertEquals(100, service.historyTurns(1001L, false));
    }

    @Test
    @DisplayName("🔴 historyTurns 要透传 isPreview（预览取草稿版配置）")
    void isPreviewIsPassedToHistoryTurns() {
        boolean[] seen = new boolean[1];
        AgentVersionProvider version = new AgentVersionProvider() {
            @Override
            public Long findModelConfigId(Long agentId, boolean isPreview) {
                return 3L;
            }

            @Override
            public Integer findHistoryTurns(Long agentId, boolean isPreview) {
                seen[0] = isPreview;
                return 5;
            }
        };
        AgentConfigServiceImpl service = new AgentConfigServiceImpl(
                providerOf(version), providerOf((ModelConnectionProvider) null));

        service.historyTurns(1001L, true);
        assertTrue(seen[0], "isPreview=true 应透传给核心 A");

        service.historyTurns(1001L, false);
        assertEquals(false, seen[0], "isPreview=false 应透传给核心 A");
    }
}