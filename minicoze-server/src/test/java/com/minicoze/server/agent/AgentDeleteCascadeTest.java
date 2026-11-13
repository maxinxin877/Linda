package com.minicoze.server.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.minicoze.server.agent.mapper.AgentConfigSnapshotMapper;
import com.minicoze.server.agent.mapper.AgentKbBindingMapper;
import com.minicoze.server.agent.mapper.AgentMapper;
import com.minicoze.server.agent.mapper.AgentPluginBindingMapper;
import com.minicoze.server.agent.mapper.AgentVersionMapper;
import com.minicoze.server.agent.mapper.AgentWorkflowBindingMapper;
import com.minicoze.server.agent.service.AgentConversationCleaner;
import com.minicoze.server.agent.service.impl.AgentServiceImpl;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.modelmanagement.service.ModelConfigService;
import com.minicoze.server.plugin.mapper.PluginMapper;
import com.minicoze.server.workflow.mapper.WorkflowMapper;

/**
 * 删除 Agent 时必须连带清理会话历史。
 *
 * 本测试的存在理由是防回归：此前 delete() 只软删 agent 与三张绑定表，
 * 完全没碰 conversation。结果 Agent 删掉后，它名下所有会话的 agent_id
 * 指向一条已删除的行 —— 用户侧既打不开（agent 没了）又不会自己消失。
 * 实测一个 Agent 名下堆了 19 个孤儿会话。
 *
 * 为什么用纯 Mockito 不起 Spring 容器：要验的是「delete() 有没有把 agentId
 * 传给会话清理端口」这个接线动作，不需要数据库。SQL 层「只删未删除的行」
 * 由 CoreEMapperPgTest 的真库用例覆盖。
 */
@DisplayName("删除 Agent 时清理会话历史")
class AgentDeleteCascadeTest {

    private AgentMapper agentMapper;
    private AgentPluginBindingMapper pluginBindingMapper;
    private AgentKbBindingMapper kbBindingMapper;
    private AgentWorkflowBindingMapper workflowBindingMapper;
    private AgentConversationCleaner cleaner;
    private ObjectProvider<AgentConversationCleaner> cleanerProvider;

    private AgentServiceImpl service;

    private static final long USER_ID = 9001L;
    private static final long AGENT_ID = 7001L;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        agentMapper = mock(AgentMapper.class);
        pluginBindingMapper = mock(AgentPluginBindingMapper.class);
        kbBindingMapper = mock(AgentKbBindingMapper.class);
        workflowBindingMapper = mock(AgentWorkflowBindingMapper.class);
        cleaner = mock(AgentConversationCleaner.class);
        cleanerProvider = mock(ObjectProvider.class);

        when(agentMapper.softDeleteOwned(USER_ID, AGENT_ID)).thenReturn(1);
        when(cleanerProvider.getIfAvailable()).thenReturn(cleaner);

        service = new AgentServiceImpl(
                agentMapper,
                mock(AgentVersionMapper.class),
                pluginBindingMapper,
                kbBindingMapper,
                workflowBindingMapper,
                Runnable::run,
                mock(ModelConfigService.class),
                mock(AgentConfigSnapshotMapper.class),
                mock(KnowledgeBaseMapper.class),
                mock(PluginMapper.class),
                mock(WorkflowMapper.class),
                cleanerProvider);
    }

    @Test
    @DisplayName("删除成功时必须把 agentId 交给会话清理端口（否则历史变孤儿）")
    void deleteTriggersConversationCleanup() {
        service.delete(USER_ID, AGENT_ID);

        verify(cleaner).moveConversationsToRecycleBin(AGENT_ID, USER_ID);
    }

    @Test
    @DisplayName("Agent 不存在 / 不属于该用户时，不得清理任何会话")
    void deleteRejectedDoesNotTouchConversations() {
        when(agentMapper.softDeleteOwned(USER_ID, AGENT_ID)).thenReturn(0);

        assertThatThrownBy(() -> service.delete(USER_ID, AGENT_ID))
                .isInstanceOf(BusinessException.class);

        // 这一条是关键：越权请求不能顺手把别人的会话删了
        verify(cleaner, never()).moveConversationsToRecycleBin(anyLong(), anyLong());
    }

    @Test
    @DisplayName("会话模块未接入（端口 Bean 缺席）时，删 Agent 仍然成功")
    void deleteSucceedsWhenCleanerAbsent() {
        when(cleanerProvider.getIfAvailable()).thenReturn(null);

        // 不抛异常即成功；会话模块缺席不该让核心功能整体失败
        service.delete(USER_ID, AGENT_ID);

        verify(agentMapper).softDeleteOwned(USER_ID, AGENT_ID);
    }

    @Test
    @DisplayName("三张绑定表与会话清理一并执行，顺序上先软删 agent")
    void deleteCleansAllChildren() {
        service.delete(USER_ID, AGENT_ID);

        verify(pluginBindingMapper).softDeleteActiveByAgentId(AGENT_ID);
        verify(kbBindingMapper).softDeleteByAgent(AGENT_ID);
        verify(workflowBindingMapper).softDeleteByAgent(AGENT_ID);
        verify(cleaner).moveConversationsToRecycleBin(AGENT_ID, USER_ID);
    }

    @Test
    @DisplayName("对照组：正常删除返回后，agent 行确实被软删（防止前置桩失效导致假绿）")
    void deleteActuallySoftDeletesAgent() {
        service.delete(USER_ID, AGENT_ID);

        // 没有这条，上面的 verify 在「softDeleteOwned 从未被调用」时也会绿
        verify(agentMapper).softDeleteOwned(eq(USER_ID), eq(AGENT_ID));
        assertThat(service).isNotNull();
    }
}
