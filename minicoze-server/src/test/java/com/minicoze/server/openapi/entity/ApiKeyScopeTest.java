package com.minicoze.server.openapi.entity;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * API Key 授权范围（scope）的判定逻辑。
 *
 * <p>这层规则一旦写错，后果是「越权调用别人的智能体」，所以单独锁住。
 */
class ApiKeyScopeTest {

    @Test
    void scopeBoundToOneAgentAllowsOnlyThatAgent() {
        ApiKeyScope scope = ApiKeyScope.ofAgent("1001");

        assertTrue(scope.allows("1001"), "绑定的智能体当然要能调");
        assertFalse(scope.allows("1002"), "没绑的智能体必须拒绝");
    }

    @Test
    void wildcardAllowsEveryAgent() {
        ApiKeyScope scope = ApiKeyScope.anyAgent();

        assertTrue(scope.allows("1001"));
        assertTrue(scope.allows("whatever"));
    }

    @Test
    void emptyScopeIsTreatedAsUnrestricted() {
        // 历史数据可能是空对象：直接判成禁止会让存量 Key 全部失效
        ApiKeyScope scope = new ApiKeyScope();

        assertTrue(scope.allows("1001"), "空 scope 按不限处理，不能把老 Key 全打死");
    }

    @Test
    void boundAgentIdIsNullWhenUnrestricted() {
        assertNull(ApiKeyScope.anyAgent().boundAgentId(), "不限时没有唯一智能体");
        assertNull(new ApiKeyScope().boundAgentId(), "空 scope 也没有唯一智能体");
    }

    @Test
    void boundAgentIdReturnsTheSingleBoundAgent() {
        assertEquals("1001", ApiKeyScope.ofAgent("1001").boundAgentId());
    }

    @Test
    void boundAgentIdIsNullWhenMultipleAgentsBound() {
        ApiKeyScope scope = new ApiKeyScope();
        scope.setAgents(List.of("1001", "1002"));

        assertNull(scope.boundAgentId(),
                "绑多个时无法确定调哪个，不带 agentId 的地址必须拒绝这种情况");
    }
}
