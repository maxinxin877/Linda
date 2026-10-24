package com.minicoze.server.agent.service.impl;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.minicoze.server.agent.dto.AgentQueryDTO;
import com.minicoze.server.agent.dto.CreateAgentRequestDTO;
import com.minicoze.server.agent.dto.SaveDraftRequestDTO;
import com.minicoze.server.agent.dto.UpdateAgentRequestDTO;
import com.minicoze.server.agent.entity.AgentEntity;
import com.minicoze.server.agent.entity.AgentVersionEntity;
import com.minicoze.server.agent.mapper.AgentMapper;
import com.minicoze.server.agent.mapper.AgentVersionMapper;
import com.minicoze.server.agent.service.AgentService;
import com.minicoze.server.agent.vo.AgentDetailVO;
import com.minicoze.server.agent.vo.AgentDraftVO;
import com.minicoze.server.agent.vo.AgentListItemVO;
import com.minicoze.server.agent.vo.AgentPageVO;
import com.minicoze.server.agent.vo.SaveDraftVO;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;

@Service
public class AgentServiceImpl implements AgentService {

    private static final String STATUS_DRAFT = "DRAFT";
    private static final String VERSION_TYPE_DRAFT = "DRAFT";

    private final AgentMapper agentMapper;
    private final AgentVersionMapper agentVersionMapper;

    public AgentServiceImpl(AgentMapper agentMapper, AgentVersionMapper agentVersionMapper) {
        this.agentMapper = agentMapper;
        this.agentVersionMapper = agentVersionMapper;
    }

    @Override
    @Transactional
    public AgentDetailVO create(Long userId, CreateAgentRequestDTO request) {
        AgentEntity agent = new AgentEntity();
        agent.setCreatedBy(userId);
        agent.setName(request.name().trim());
        agent.setDescription(trimToNull(request.description()));
        agent.setAvatarUrl(trimToNull(request.avatarUrl()));
        agent.setStatus(STATUS_DRAFT);
        agent.setRevision(0L);
        agentMapper.insert(agent);

        AgentVersionEntity draft = new AgentVersionEntity();
        draft.setAgentId(agent.getId());
        draft.setVersionNo(1);
        draft.setVersionType(VERSION_TYPE_DRAFT);
        draft.setCreatedBy(userId);
        agentVersionMapper.insert(draft);

        agent.setCurrentDraftId(draft.getId());
        agentMapper.updateById(agent);

        AgentEntity created = agentMapper.selectById(agent.getId());
        return toDetail(created);
    }

    @Override
    public AgentPageVO list(Long userId, AgentQueryDTO query) {
        long offset = (long) (query.page() - 1) * query.pageSize();
        List<AgentEntity> rows = agentMapper.selectPageByOwner(
                userId, query.status(), query.name(), query.pageSize(), offset);
        long total = agentMapper.countByOwner(userId, query.status(), query.name());
        List<AgentListItemVO> items = rows.stream().map(this::toListItem).toList();
        return new AgentPageVO(items, total, query.page(), query.pageSize());
    }

    @Override
    public AgentDetailVO get(Long userId, Long agentId) {
        AgentEntity agent = agentMapper.selectOwnedActive(userId, agentId);
        if (agent == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return toDetail(agent);
    }

    @Override
    public AgentDetailVO update(Long userId, Long agentId, UpdateAgentRequestDTO request) {
        int updated = agentMapper.updateBasics(
                userId, agentId, request.revision(), request.name().trim(),
                trimToNull(request.description()), trimToNull(request.avatarUrl()));
        if (updated != 1) {
            AgentEntity agent = agentMapper.selectOwnedActive(userId, agentId);
            if (agent == null) throw new BusinessException(ErrorCode.NOT_FOUND);
            throw new BusinessException(ErrorCode.AGENT_DRAFT_CONFLICT);
        }
        return toDetail(agentMapper.selectOwnedActive(userId, agentId));
    }

    @Override
    public AgentDraftVO getDraft(Long userId, Long agentId) {
        AgentEntity agent = agentMapper.selectOwnedActive(userId, agentId);
        if (agent == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        AgentVersionEntity draft = agentVersionMapper.selectDraft(agent.getCurrentDraftId(), agentId);
        if (draft == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return new AgentDraftVO(
                stringValue(agent.getId()),
                stringValue(draft.getId()),
                stringValue(agent.getRevision()),
                draft.getSystemPrompt(),
                draft.getWelcomeMessage(),
                stringValue(draft.getModelConfigId()),
                draft.getModelProvider(),
                draft.getModelName(),
                draft.getTemperature(),
                draft.getTopP(),
                draft.getMaxTokens(),
                draft.getHistoryTurns());
    }

    @Override
    @Transactional
    public SaveDraftVO saveDraft(Long userId, Long agentId, SaveDraftRequestDTO request) {
        AgentEntity agent = agentMapper.selectOwnedActive(userId, agentId);
        if (agent == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        if (!agent.getRevision().equals(request.revision())) throw new BusinessException(ErrorCode.AGENT_DRAFT_CONFLICT);
        AgentVersionEntity draft = agentVersionMapper.selectDraft(agent.getCurrentDraftId(), agentId);
        if (draft == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        draft.setSystemPrompt(trimToNull(request.systemPrompt()));
        draft.setWelcomeMessage(trimToNull(request.welcomeMessage()));
        draft.setModelConfigId(request.modelConfigId());
        draft.setTemperature(request.temperature());
        draft.setTopP(request.topP());
        draft.setMaxTokens(request.maxTokens());
        agentVersionMapper.updateById(draft);
        if (agentMapper.bumpRevision(userId, agentId, request.revision()) != 1) throw new BusinessException(ErrorCode.AGENT_DRAFT_CONFLICT);
        return new SaveDraftVO(agentId.toString(), draft.getId().toString(), Long.toString(request.revision() + 1));
    }

    private AgentDetailVO toDetail(AgentEntity agent) {
        return new AgentDetailVO(
                stringValue(agent.getId()),
                agent.getName(),
                agent.getDescription(),
                agent.getAvatarUrl(),
                agent.getStatus(),
                stringValue(agent.getCurrentDraftId()),
                stringValue(agent.getPublishedVersionId()),
                stringValue(agent.getRevision()),
                stringValue(agent.getCreatedBy()),
                agent.getCreatedAt(),
                agent.getUpdatedAt());
    }

    private AgentListItemVO toListItem(AgentEntity agent) {
        return new AgentListItemVO(
                stringValue(agent.getId()),
                agent.getName(),
                agent.getDescription(),
                agent.getAvatarUrl(),
                agent.getStatus(),
                stringValue(agent.getRevision()),
                agent.getCreatedAt(),
                agent.getUpdatedAt());
    }

    private String stringValue(Long value) {
        return value == null ? null : value.toString();
    }

    private String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
