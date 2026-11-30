package com.minicoze.server.agent.service;

import com.minicoze.server.agent.dto.AgentQueryDTO;
import com.minicoze.server.agent.dto.CreateAgentRequestDTO;
import com.minicoze.server.agent.dto.SaveDraftRequestDTO;
import com.minicoze.server.agent.dto.SaveKnowledgeBindingsRequestDTO;
import com.minicoze.server.agent.dto.SaveWorkflowBindingsRequestDTO;
import com.minicoze.server.agent.dto.SavePluginBindingsRequestDTO;
import com.minicoze.server.agent.dto.UpdateAgentRequestDTO;
import com.minicoze.server.agent.dto.SaveAgentConfigurationRequestDTO;
import com.minicoze.server.agent.vo.AgentDetailVO;
import com.minicoze.server.agent.vo.AgentDraftVO;
import com.minicoze.server.agent.vo.AgentPageVO;
import com.minicoze.server.agent.vo.SaveDraftVO;
import com.minicoze.server.agent.dto.PublishAgentRequestDTO;
import com.minicoze.server.agent.vo.PublishAgentVO;
import com.minicoze.server.agent.vo.ResourceBindingVO;
import com.minicoze.server.agent.vo.PluginBindingVO;
import com.minicoze.server.agent.vo.AgentRuntimeConfigVO;
import com.minicoze.server.agent.vo.AgentRevisionVO;
import com.minicoze.server.agent.vo.AgentConfigurationVO;
import java.util.List;

public interface AgentService extends AgentResourceBindingQueryService {

    AgentDetailVO create(Long userId, CreateAgentRequestDTO request);

    AgentPageVO list(Long userId, AgentQueryDTO query);

    AgentDetailVO get(Long userId, Long agentId);

    AgentDetailVO update(Long userId, Long agentId, UpdateAgentRequestDTO request);

    AgentDraftVO getDraft(Long userId, Long agentId);

    SaveDraftVO saveDraft(Long userId, Long agentId, SaveDraftRequestDTO request);
    AgentConfigurationVO saveConfiguration(Long userId, Long agentId, SaveAgentConfigurationRequestDTO request);

    /** 判断模型是否被未删除 Agent 的任一版本引用，不查询配置快照表。 */
    boolean existsModelConfigReference(Long modelConfigId);

    AgentRevisionVO saveKnowledgeBindings(Long userId, Long agentId, SaveKnowledgeBindingsRequestDTO request);
    List<ResourceBindingVO> getKnowledgeBindings(Long userId, Long agentId);
    AgentRevisionVO deleteKnowledgeBinding(Long userId, Long agentId, Long knowledgeBaseId);
    AgentRevisionVO saveWorkflowBindings(Long userId, Long agentId, SaveWorkflowBindingsRequestDTO request);
    List<ResourceBindingVO> getWorkflowBindings(Long userId, Long agentId);
    AgentRevisionVO deleteWorkflowBinding(Long userId, Long agentId, Long bindId);

    void delete(Long userId, Long agentId);
    List<PluginBindingVO> getPluginBindings(Long userId, Long agentId);
    AgentRevisionVO savePluginBindings(Long userId, Long agentId, SavePluginBindingsRequestDTO request);
    AgentRevisionVO deletePluginBinding(Long userId, Long agentId, Long pluginId);
    AgentRuntimeConfigVO getRuntimeConfig(Long agentId, boolean isPreview);
    default AgentRuntimeConfigVO getRuntimeConfig(Long agentId, boolean isPreview,
                                                   Long publishedVersionId) {
        return getRuntimeConfig(agentId, isPreview);
    }
    PublishAgentVO publish(Long userId, Long agentId, PublishAgentRequestDTO request);
}
