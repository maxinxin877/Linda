package com.minicoze.server.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import com.minicoze.server.agent.dto.PublishAgentRequestDTO;
import com.minicoze.server.agent.dto.SaveAgentConfigurationRequestDTO;
import com.minicoze.server.agent.dto.SaveDraftRequestDTO;
import com.minicoze.server.agent.entity.AgentConfigSnapshotEntity;
import com.minicoze.server.agent.entity.AgentEntity;
import com.minicoze.server.agent.entity.AgentVersionEntity;
import com.minicoze.server.agent.entity.AgentPluginBindingEntity;
import com.minicoze.server.agent.entity.AgentKbBindingEntity;
import com.minicoze.server.agent.entity.AgentWorkflowBindingEntity;
import com.minicoze.server.agent.mapper.AgentConfigSnapshotMapper;
import com.minicoze.server.agent.mapper.AgentVersionBindingSnapshotMapper;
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
import com.minicoze.server.modelmanagement.vo.ModelConfigVO;
import com.minicoze.server.plugin.mapper.PluginMapper;
import com.minicoze.server.workflow.mapper.WorkflowMapper;

@DisplayName("Agent 视觉模型配置")
class AgentVisionConfigTest {

    private static final long USER_ID = 9001L;
    private static final long AGENT_ID = 7001L;
    private static final long DRAFT_ID = 8001L;
    private static final long CHAT_MODEL_ID = 9101L;
    private static final long VISION_MODEL_ID = 9102L;

    private AgentMapper agentMapper;
    private AgentVersionMapper versionMapper;
    private AgentConfigSnapshotMapper snapshotMapper;
    private AgentVersionBindingSnapshotMapper bindingSnapshotMapper;
    private ModelConfigService modelConfigService;
    private AgentPluginBindingMapper pluginBindingMapper;
    private AgentKbBindingMapper kbBindingMapper;
    private AgentWorkflowBindingMapper workflowBindingMapper;
    private AgentServiceImpl service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        agentMapper = mock(AgentMapper.class);
        versionMapper = mock(AgentVersionMapper.class);
        snapshotMapper = mock(AgentConfigSnapshotMapper.class);
        bindingSnapshotMapper = mock(AgentVersionBindingSnapshotMapper.class);
        modelConfigService = mock(ModelConfigService.class);
        pluginBindingMapper = mock(AgentPluginBindingMapper.class);
        kbBindingMapper = mock(AgentKbBindingMapper.class);
        workflowBindingMapper = mock(AgentWorkflowBindingMapper.class);
        ObjectProvider<AgentConversationCleaner> cleanerProvider = mock(ObjectProvider.class);
        service = new AgentServiceImpl(agentMapper, versionMapper,
                pluginBindingMapper, kbBindingMapper, workflowBindingMapper, Runnable::run, modelConfigService,
                snapshotMapper, bindingSnapshotMapper, mock(KnowledgeBaseMapper.class),
                mock(PluginMapper.class), mock(WorkflowMapper.class),
                mock(com.minicoze.server.workflow.mapper.WorkflowVersionMapper.class),
                cleanerProvider);
    }

    @Test
    @DisplayName("保存草稿会持久化并回显 vision 模型 ID")
    void saveDraftPersistsVisionModel() {
        AgentEntity agent = agent(1L);
        AgentVersionEntity draft = version(DRAFT_ID);
        when(agentMapper.selectOwnedActive(USER_ID, AGENT_ID)).thenReturn(agent);
        when(versionMapper.selectDraft(DRAFT_ID, AGENT_ID)).thenReturn(draft);
        when(modelConfigService.detail(VISION_MODEL_ID, USER_ID)).thenReturn(model("vision", "active"));
        when(agentMapper.bumpRevision(USER_ID, AGENT_ID, 1L)).thenReturn(1);

        service.saveDraft(USER_ID, AGENT_ID, draftRequest(VISION_MODEL_ID));

        assertThat(draft.getVisionConfigId()).isEqualTo(VISION_MODEL_ID);
        verify(versionMapper).updateById(draft);
    }

    @Test
    @DisplayName("完整配置保存后草稿接口回显视觉模型 ID")
    void saveConfigurationAndGetDraftReturnVisionModel() {
        AgentEntity current = agent(1L);
        AgentEntity updated = agent(2L);
        AgentVersionEntity draft = version(DRAFT_ID);
        when(agentMapper.selectOwnedActive(USER_ID, AGENT_ID)).thenReturn(current, updated);
        when(versionMapper.selectDraft(DRAFT_ID, AGENT_ID)).thenReturn(draft);
        when(agentMapper.updateBasics(USER_ID, AGENT_ID, 1L, "Agent", null, null)).thenReturn(1);
        when(modelConfigService.detail(VISION_MODEL_ID, USER_ID)).thenReturn(model("vision", "active"));

        var result = service.saveConfiguration(USER_ID, AGENT_ID,
                new SaveAgentConfigurationRequestDTO(1L, "Agent", null, null, "prompt", "welcome",
                        null, VISION_MODEL_ID, new BigDecimal("0.7"), BigDecimal.ONE, 1024, 10, 6));

        assertThat(result.draft().visionConfigId()).isEqualTo(Long.toString(VISION_MODEL_ID));
        var draftResult = service.getDraft(USER_ID, AGENT_ID);
        assertThat(draftResult.visionConfigId()).isEqualTo(Long.toString(VISION_MODEL_ID));
    }

    @Test
    @DisplayName("页面显示默认值时重复保存不会递增 revision")
    void unchangedConfigurationWithDisplayedDefaultsDoesNotUpdate() {
        AgentEntity agent = agent(1L);
        agent.setName("Agent");
        AgentVersionEntity draft = version(DRAFT_ID);
        draft.setSystemPrompt("prompt");
        draft.setWelcomeMessage("welcome");
        when(agentMapper.selectOwnedActive(USER_ID, AGENT_ID)).thenReturn(agent);
        when(versionMapper.selectDraft(DRAFT_ID, AGENT_ID)).thenReturn(draft);

        var result = service.saveConfiguration(USER_ID, AGENT_ID,
                new SaveAgentConfigurationRequestDTO(1L, "Agent", null, null, "prompt", "welcome",
                        null, null, new BigDecimal("0.70"), new BigDecimal("1.00"),
                        1024, 10, 3));

        assertThat(result.agent().revision()).isEqualTo("1");
        verify(agentMapper, never()).updateBasics(any(), any(), any(), any(), any(), any());
        verify(versionMapper, never()).updateById(any(AgentVersionEntity.class));
    }

    @Test
    @DisplayName("保存草稿拒绝 chat 模型作为视觉模型")
    void saveDraftRejectsNonVisionModel() {
        when(agentMapper.selectOwnedActive(USER_ID, AGENT_ID)).thenReturn(agent(1L));
        when(versionMapper.selectDraft(DRAFT_ID, AGENT_ID)).thenReturn(version(DRAFT_ID));
        when(modelConfigService.detail(VISION_MODEL_ID, USER_ID)).thenReturn(model("chat", "active"));

        assertThatThrownBy(() -> service.saveDraft(USER_ID, AGENT_ID, draftRequest(VISION_MODEL_ID)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不是视觉理解类型");
    }

    @Test
    @DisplayName("保存草稿拒绝已停用的视觉模型")
    void saveDraftRejectsInactiveVisionModel() {
        when(agentMapper.selectOwnedActive(USER_ID, AGENT_ID)).thenReturn(agent(1L));
        when(versionMapper.selectDraft(DRAFT_ID, AGENT_ID)).thenReturn(version(DRAFT_ID));
        when(modelConfigService.detail(VISION_MODEL_ID, USER_ID)).thenReturn(model("vision", "inactive"));

        assertThatThrownBy(() -> service.saveDraft(USER_ID, AGENT_ID, draftRequest(VISION_MODEL_ID)))
                .isInstanceOf(BusinessException.class)
                .extracting(error -> ((BusinessException) error).getCode())
                .isEqualTo(44007);
    }

    @Test
    @DisplayName("运行配置返回视觉模型 ID")
    void runtimeConfigReturnsVisionModel() {
        AgentEntity agent = agent(1L);
        agent.setPublishedVersionId(DRAFT_ID);
        AgentVersionEntity published = version(DRAFT_ID);
        // 非预览链路只接受已发布版本（核心 A 二期新增的校验），
        // 这里桩的是「已发布版本」，类型必须跟着改，否则报「指定版本不是已发布版本」
        published.setVersionType("PUBLISHED");
        // 非预览链路要求该版本有完整绑定快照（V2.0.3 起），否则直接报错
        var completeSnapshot = new com.minicoze.server.agent.entity.AgentConfigSnapshotEntity();
        completeSnapshot.setBindingSnapshotComplete(true);
        when(snapshotMapper.selectByAgentVersionId(DRAFT_ID)).thenReturn(completeSnapshot);
        when(bindingSnapshotMapper.selectByVersion(AGENT_ID, DRAFT_ID))
                .thenReturn(List.of());
        published.setVisionConfigId(VISION_MODEL_ID);
        when(agentMapper.selectActiveById(AGENT_ID)).thenReturn(agent);
        when(versionMapper.selectByVersionId(eq(AGENT_ID), eq(DRAFT_ID))).thenReturn(published);
        when(pluginBindingMapper.selectActiveByAgentId(AGENT_ID)).thenReturn(List.<AgentPluginBindingEntity>of());
        when(kbBindingMapper.selectActive(AGENT_ID)).thenReturn(List.<AgentKbBindingEntity>of());
        when(workflowBindingMapper.selectActive(AGENT_ID)).thenReturn(List.<AgentWorkflowBindingEntity>of());

        var config = service.getRuntimeConfig(AGENT_ID, false);

        assertThat(config.visionConfigId()).isEqualTo(Long.toString(VISION_MODEL_ID));
    }

    @Test
    @DisplayName("发布时复制视觉模型并写入配置快照")
    void publishCopiesVisionModelIntoVersionAndSnapshot() {
        AgentEntity agent = agent(1L);
        AgentVersionEntity draft = version(DRAFT_ID);
        draft.setModelConfigId(CHAT_MODEL_ID);
        draft.setSystemPrompt("You are a test agent");
        draft.setVisionConfigId(VISION_MODEL_ID);
        when(agentMapper.selectOwnedActive(USER_ID, AGENT_ID)).thenReturn(agent);
        when(versionMapper.selectDraft(DRAFT_ID, AGENT_ID)).thenReturn(draft);
        when(modelConfigService.detail(CHAT_MODEL_ID, USER_ID)).thenReturn(model("chat", "active"));
        when(modelConfigService.detail(VISION_MODEL_ID, USER_ID)).thenReturn(model("vision", "active"));
        when(versionMapper.maxVersionNo(AGENT_ID)).thenReturn(1);
        when(agentMapper.publish(USER_ID, AGENT_ID, 9002L, 1L)).thenReturn(1);
        doAnswer(invocation -> {
            AgentVersionEntity inserted = invocation.getArgument(0);
            inserted.setId(9002L);
            return 1;
        }).when(versionMapper).insert(any(AgentVersionEntity.class));

        service.publish(USER_ID, AGENT_ID, new PublishAgentRequestDTO(1L));

        ArgumentCaptor<AgentVersionEntity> versionCaptor = ArgumentCaptor.forClass(AgentVersionEntity.class);
        verify(versionMapper).insert(versionCaptor.capture());
        assertThat(versionCaptor.getValue().getVisionConfigId()).isEqualTo(VISION_MODEL_ID);

        ArgumentCaptor<AgentConfigSnapshotEntity> snapshotCaptor =
                ArgumentCaptor.forClass(AgentConfigSnapshotEntity.class);
        verify(snapshotMapper).insert(snapshotCaptor.capture());
        Map<String, Object> config = snapshotCaptor.getValue().getConfigJson();
        assertThat(config).containsEntry("visionConfigId", VISION_MODEL_ID)
                .containsKey("toolCallLimit");
    }

    private static SaveDraftRequestDTO draftRequest(Long visionId) {
        return new SaveDraftRequestDTO(1L, "prompt", "welcome", null, visionId,
                new BigDecimal("0.7"), BigDecimal.ONE, 1024, 10, 6);
    }

    private static AgentEntity agent(long revision) {
        AgentEntity agent = new AgentEntity();
        agent.setId(AGENT_ID);
        agent.setCreatedBy(USER_ID);
        agent.setRevision(revision);
        agent.setCurrentDraftId(DRAFT_ID);
        return agent;
    }

    private static AgentVersionEntity version(long id) {
        AgentVersionEntity version = new AgentVersionEntity();
        version.setId(id);
        version.setAgentId(AGENT_ID);
        version.setVersionNo(1);
        version.setVersionType("DRAFT");
        version.setCreatedBy(USER_ID);
        return version;
    }

    private static ModelConfigVO model(String type, String status) {
        return new ModelConfigVO("9102", "provider", "Provider", "Test model", "model",
                type, null, null, null, null, status, null, null, null);
    }
}
