package com.minicoze.server.agent.service;

import com.minicoze.server.agent.dto.AgentQueryDTO;
import com.minicoze.server.agent.dto.CreateAgentRequestDTO;
import com.minicoze.server.agent.dto.SaveDraftRequestDTO;
import com.minicoze.server.agent.dto.UpdateAgentRequestDTO;
import com.minicoze.server.agent.vo.AgentDetailVO;
import com.minicoze.server.agent.vo.AgentDraftVO;
import com.minicoze.server.agent.vo.AgentPageVO;
import com.minicoze.server.agent.vo.SaveDraftVO;

public interface AgentService {

    AgentDetailVO create(Long userId, CreateAgentRequestDTO request);

    AgentPageVO list(Long userId, AgentQueryDTO query);

    AgentDetailVO get(Long userId, Long agentId);

    AgentDetailVO update(Long userId, Long agentId, UpdateAgentRequestDTO request);

    AgentDraftVO getDraft(Long userId, Long agentId);

    SaveDraftVO saveDraft(Long userId, Long agentId, SaveDraftRequestDTO request);
}
