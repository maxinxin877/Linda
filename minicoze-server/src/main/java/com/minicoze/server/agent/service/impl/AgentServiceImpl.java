package com.minicoze.server.agent.service.impl;

import java.util.List;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.minicoze.server.agent.dto.AgentQueryDTO;
import com.minicoze.server.agent.dto.CreateAgentRequestDTO;
import com.minicoze.server.agent.dto.SaveDraftRequestDTO;
import com.minicoze.server.agent.dto.SaveAgentConfigurationRequestDTO;
import com.minicoze.server.agent.dto.SaveKnowledgeBindingsRequestDTO;
import com.minicoze.server.agent.dto.SaveWorkflowBindingsRequestDTO;
import com.minicoze.server.agent.dto.SavePluginBindingsRequestDTO;
import com.minicoze.server.agent.dto.PublishAgentRequestDTO;
import com.minicoze.server.modelmanagement.service.ModelConfigService;
import com.minicoze.server.modelmanagement.vo.ModelConfigVO;
import com.minicoze.server.agent.dto.UpdateAgentRequestDTO;
import com.minicoze.server.agent.entity.AgentEntity;
import com.minicoze.server.agent.entity.AgentVersionEntity;
import com.minicoze.server.agent.mapper.AgentMapper;
import com.minicoze.server.agent.mapper.AgentPluginBindingMapper;
import com.minicoze.server.agent.mapper.AgentVersionMapper;
import com.minicoze.server.agent.service.AgentService;
import com.minicoze.server.agent.vo.AgentDetailVO;
import com.minicoze.server.agent.vo.AgentDraftVO;
import com.minicoze.server.agent.vo.AgentListItemVO;
import com.minicoze.server.agent.vo.AgentPageVO;
import com.minicoze.server.agent.vo.SaveDraftVO;
import com.minicoze.server.agent.vo.AgentConfigurationVO;
import com.minicoze.server.agent.vo.ResourceBindingVO;
import com.minicoze.server.agent.vo.AgentRuntimeConfigVO;
import com.minicoze.server.agent.vo.AgentRevisionVO;
import com.minicoze.server.agent.vo.PluginBindingVO;
import com.minicoze.server.agent.vo.PublishAgentVO;
import com.minicoze.server.agent.vo.AgentBindingSnapshotVO;
import com.minicoze.server.agent.mapper.AgentConfigSnapshotMapper;
import com.minicoze.server.agent.entity.AgentConfigSnapshotEntity;
import com.minicoze.server.agent.mapper.AgentVersionBindingSnapshotMapper;
import com.minicoze.server.agent.entity.AgentVersionBindingSnapshotEntity;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import com.minicoze.server.agent.mapper.AgentKbBindingMapper;
import com.minicoze.server.agent.mapper.AgentWorkflowBindingMapper;
import com.minicoze.server.agent.entity.AgentKbBindingEntity;
import com.minicoze.server.agent.entity.AgentWorkflowBindingEntity;
import com.minicoze.server.agent.entity.AgentPluginBindingEntity;
import java.util.List;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.plugin.entity.PluginEntity;
import com.minicoze.server.plugin.mapper.PluginMapper;
import com.minicoze.server.workflow.entity.WorkflowEntity;
import com.minicoze.server.workflow.mapper.WorkflowMapper;
import com.minicoze.server.workflow.mapper.WorkflowVersionMapper;
import com.minicoze.server.agent.service.AgentConversationCleaner;
import org.springframework.beans.factory.ObjectProvider;


@Service
public class AgentServiceImpl implements AgentService {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(AgentServiceImpl.class);

    private static final String STATUS_DRAFT = "DRAFT";
    private static final String VERSION_TYPE_DRAFT = "DRAFT";

    private final AgentMapper agentMapper;
    private final AgentVersionMapper agentVersionMapper;
    private final AgentPluginBindingMapper agentPluginBindingMapper;
    private final AgentKbBindingMapper kbBindingMapper;
    private final AgentWorkflowBindingMapper workflowBindingMapper;
    private final Executor traceExecutor;
    private final ModelConfigService modelConfigService;
    private final AgentConfigSnapshotMapper snapshotMapper;
    private final AgentVersionBindingSnapshotMapper bindingSnapshotMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final PluginMapper pluginMapper;
    private final WorkflowMapper workflowMapper;
    private final WorkflowVersionMapper workflowVersionMapper;
    /**
     * 会话清理端口，由 conversation 模块的 adapter 实现。
     *
     * 用 ObjectProvider 而不是直注入：会话模块尚未接入时容器里没有该 Bean，
     * 直注入会让整个应用起不来。此时删 Agent 仍然成功，只是不清理会话。
     */
    private final ObjectProvider<AgentConversationCleaner> conversationCleaner;

    @Autowired
    public AgentServiceImpl(AgentMapper agentMapper, AgentVersionMapper agentVersionMapper,
                            AgentPluginBindingMapper agentPluginBindingMapper,
                            AgentKbBindingMapper kbBindingMapper,
                            AgentWorkflowBindingMapper workflowBindingMapper,
                            @Qualifier("traceExecutor") Executor traceExecutor, @Lazy ModelConfigService modelConfigService,
                            AgentConfigSnapshotMapper snapshotMapper,
                            AgentVersionBindingSnapshotMapper bindingSnapshotMapper,
                            KnowledgeBaseMapper knowledgeBaseMapper, PluginMapper pluginMapper,
                            WorkflowMapper workflowMapper, WorkflowVersionMapper workflowVersionMapper,
                            ObjectProvider<AgentConversationCleaner> conversationCleaner) {
        this.agentMapper = agentMapper;
        this.agentVersionMapper = agentVersionMapper;
        this.agentPluginBindingMapper = agentPluginBindingMapper;
        this.kbBindingMapper = kbBindingMapper;
        this.workflowBindingMapper = workflowBindingMapper;
        this.traceExecutor = traceExecutor;
        this.modelConfigService = modelConfigService;
        this.snapshotMapper = snapshotMapper;
        this.bindingSnapshotMapper = bindingSnapshotMapper;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.pluginMapper = pluginMapper;
        this.workflowMapper = workflowMapper;
        this.workflowVersionMapper = workflowVersionMapper;
        this.conversationCleaner = conversationCleaner;
    }

    /** 兼容不调用发布快照能力的既有单测构造点。 */
    public AgentServiceImpl(AgentMapper agentMapper, AgentVersionMapper agentVersionMapper,
                            AgentPluginBindingMapper agentPluginBindingMapper,
                            AgentKbBindingMapper kbBindingMapper,
                            AgentWorkflowBindingMapper workflowBindingMapper,
                            @Qualifier("traceExecutor") Executor traceExecutor,
                            @Lazy ModelConfigService modelConfigService,
                            AgentConfigSnapshotMapper snapshotMapper,
                            KnowledgeBaseMapper knowledgeBaseMapper, PluginMapper pluginMapper,
                            WorkflowMapper workflowMapper,
                            ObjectProvider<AgentConversationCleaner> conversationCleaner) {
        this(agentMapper, agentVersionMapper, agentPluginBindingMapper, kbBindingMapper,
                workflowBindingMapper, traceExecutor, modelConfigService, snapshotMapper, null,
                knowledgeBaseMapper, pluginMapper, workflowMapper, null, conversationCleaner);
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
                draft.getHistoryTurns(),
                draft.getToolCallLimit(),
                stringValue(draft.getVisionConfigId()));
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
        if (request.modelConfigId() != null) {
            ModelConfigVO model = requireActiveModel(request.modelConfigId(), userId);
            draft.setModelProvider(model.providerCode());
            draft.setModelName(model.modelName());
        } else { draft.setModelProvider(null); draft.setModelName(null); }
        draft.setTemperature(request.temperature());
        draft.setTopP(request.topP());
        draft.setMaxTokens(request.maxTokens());
        draft.setHistoryTurns(request.historyTurns());
        draft.setToolCallLimit(request.toolCallLimit());
        draft.setVisionConfigId(request.visionConfigId());
        if (request.visionConfigId() != null) {
            requireActiveVisionModel(request.visionConfigId(), userId);
        }
        agentVersionMapper.updateById(draft);
        if (agentMapper.bumpRevision(userId, agentId, request.revision()) != 1) throw new BusinessException(ErrorCode.AGENT_DRAFT_CONFLICT);
        return new SaveDraftVO(agentId.toString(), draft.getId().toString(), Long.toString(request.revision() + 1));
    }

    @Override
    @Transactional
    public AgentConfigurationVO saveConfiguration(Long userId, Long agentId, SaveAgentConfigurationRequestDTO request) {
        AgentEntity agent = agentMapper.selectOwnedActive(userId, agentId);
        if (agent == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        if (!agent.getRevision().equals(request.revision())) throw new BusinessException(ErrorCode.AGENT_DRAFT_CONFLICT);
        AgentVersionEntity draft = agentVersionMapper.selectDraft(agent.getCurrentDraftId(), agentId);
        if (draft == null) throw new BusinessException(ErrorCode.NOT_FOUND);

        String name = request.name().trim();
        String description = trimToNull(request.description());
        String avatarUrl = trimToNull(request.avatarUrl());
        String systemPrompt = trimToNull(request.systemPrompt());
        String welcomeMessage = trimToNull(request.welcomeMessage());
        if (sameConfiguration(agent, draft, request, name, description, avatarUrl,
                systemPrompt, welcomeMessage)) {
            return new AgentConfigurationVO(toDetail(agent), toDraftVO(agent, draft));
        }

        int updated = agentMapper.updateBasics(userId, agentId, request.revision(), name,
                description, avatarUrl);
        if (updated != 1) throw new BusinessException(ErrorCode.AGENT_DRAFT_CONFLICT);
        draft.setSystemPrompt(systemPrompt);
        draft.setWelcomeMessage(welcomeMessage);
        draft.setModelConfigId(request.modelConfigId());
        if (request.modelConfigId() != null) {
            ModelConfigVO model = requireActiveModel(request.modelConfigId(), userId);
            draft.setModelProvider(model.providerCode());
            draft.setModelName(model.modelName());
        } else {
            draft.setModelProvider(null);
            draft.setModelName(null);
        }
        draft.setTemperature(request.temperature());
        draft.setTopP(request.topP());
        draft.setMaxTokens(request.maxTokens());
        draft.setHistoryTurns(request.historyTurns());
        draft.setToolCallLimit(request.toolCallLimit());
        draft.setVisionConfigId(request.visionConfigId());
        if (request.visionConfigId() != null) {
            requireActiveVisionModel(request.visionConfigId(), userId);
        }
        agentVersionMapper.updateById(draft);
        // 基础信息更新和草稿保存共用一次版本递增，避免前端在两个接口之间丢失 revision。
        // updateBasics 已递增 revision，因此这里不再调用 bumpRevision。
        AgentEntity latest = agentMapper.selectOwnedActive(userId, agentId);
        if (latest == null || !Long.toString(request.revision() + 1).equals(Long.toString(latest.getRevision()))) {
            throw new BusinessException(ErrorCode.AGENT_DRAFT_CONFLICT);
        }
        return new AgentConfigurationVO(toDetail(latest), toDraftVO(latest, draft));
    }

    @Override
    public boolean existsModelConfigReference(Long modelConfigId) {
        return modelConfigId != null && agentVersionMapper.existsModelConfigReference(modelConfigId);
    }

    @Override
    @Transactional
    public AgentRevisionVO saveKnowledgeBindings(Long userId, Long agentId, SaveKnowledgeBindingsRequestDTO request) {
        // 知识库绑定归核心 B，核心 A 只校验归属后原样转发；items 即完整列表，空列表表示清空
        if (agentMapper.selectOwnedActive(userId, agentId) == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        for (var item : request.items()) {
            Long kbId = parseId(item.knowledgeBaseId(), "knowledgeBaseId");
            KnowledgeBaseEntity kb = knowledgeBaseMapper.selectById(kbId);
            if (kb == null || !userId.equals(kb.getCreatedBy()) || !"ACTIVE".equalsIgnoreCase(kb.getStatus()) || kb.getDeletedAt() != null) {
                // 用知识库专属码（44001 / HTTP 200）：与知识库模块其余「不存在或无权访问」保持一致，
                // 前端按业务码提示「知识库不存在」，而不是当成 HTTP 404 的网络错误。
                throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在或无权访问");
            }
        }
        AgentEntity current = agentMapper.selectOwnedActive(userId, agentId);
        if (!knowledgeBindingsChanged(agentId, request)) {
            return bindingRevision(current, false);
        }
        kbBindingMapper.softDeleteByAgent(agentId);
        for (var item : request.items()) {
            Long kbId = parseId(item.knowledgeBaseId(), "knowledgeBaseId");
            AgentKbBindingEntity binding = kbBindingMapper.selectAny(agentId, kbId);
            if (binding == null) {
                binding = new AgentKbBindingEntity();
                binding.setAgentId(agentId);
                binding.setKnowledgeBaseId(kbId);
            }
            binding.setCreatedBy(userId);
            binding.setEnabled(item.enabled() == null || item.enabled());
            binding.setTopK(item.topK());
            binding.setScoreThreshold(item.scoreThreshold());
            if (binding.getId() == null) kbBindingMapper.insert(binding); else kbBindingMapper.revive(binding);
        }
        return bumpBindingRevision(userId, agentId);
    }

    @Override
    public List<ResourceBindingVO> getKnowledgeBindings(Long userId, Long agentId) {
        requireAgent(userId, agentId);
        return kbBindingMapper.selectAllActive(agentId).stream().map(e -> new ResourceBindingVO(
                e.getId().toString(), agentId.toString(), e.getKnowledgeBaseId().toString(), e.getEnabled(),
                e.getTopK(), e.getScoreThreshold(), null, cn(e.getCreatedAt()))).toList();
    }

    @Override
    public AgentRevisionVO deleteKnowledgeBinding(Long userId, Long agentId, Long knowledgeBaseId) {
        requireAgent(userId, agentId);
        AgentEntity current = agentMapper.selectOwnedActive(userId, agentId);
        if (kbBindingMapper.selectAllActive(agentId).stream()
                .noneMatch(binding -> knowledgeBaseId.equals(binding.getKnowledgeBaseId()))) {
            return bindingRevision(current, false);
        }
        kbBindingMapper.softDeleteOne(agentId, knowledgeBaseId);
        return bumpBindingRevision(userId, agentId);
    }

    @Override
    @Transactional
    public AgentRevisionVO saveWorkflowBindings(Long userId, Long agentId, SaveWorkflowBindingsRequestDTO request) {
        requireAgent(userId, agentId);
        AgentEntity current = agentMapper.selectOwnedActive(userId, agentId);
        if (!workflowBindingsChanged(agentId, request)) {
            return bindingRevision(current, false);
        }
        workflowBindingMapper.softDeleteByAgent(agentId);
        for (var item : request.items()) {
            Long workflowId = parseId(item.workflowId(), "workflowId");
            WorkflowEntity workflow = workflowMapper.selectById(workflowId);
            if (workflow == null || !"active".equalsIgnoreCase(workflow.getStatus()) || workflow.getDeletedAt() != null) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "工作流不存在或不可用");
            }
            AgentWorkflowBindingEntity binding = workflowBindingMapper.selectAny(agentId, workflowId);
            if (binding == null) { binding = new AgentWorkflowBindingEntity(); binding.setAgentId(agentId); binding.setWorkflowId(workflowId); }
            binding.setCreatedBy(userId);
            binding.setEnabled(item.enabled() == null || item.enabled()); binding.setConfigJson(item.configJson());
            if (binding.getId() == null) workflowBindingMapper.insert(binding); else workflowBindingMapper.revive(binding);
        }
        return bumpBindingRevision(userId, agentId);
    }

    @Override
    public List<ResourceBindingVO> getWorkflowBindings(Long userId, Long agentId) {
        requireAgent(userId, agentId);
        return workflowBindingMapper.selectAllActive(agentId).stream().map(e -> new ResourceBindingVO(
                e.getId().toString(), agentId.toString(), e.getWorkflowId().toString(), e.getEnabled(),
                null, null, e.getConfigJson(), cn(e.getCreatedAt()))).toList();
    }

    @Override
    public AgentRevisionVO deleteWorkflowBinding(Long userId, Long agentId, Long bindId) {
        requireAgent(userId, agentId);
        AgentEntity current = agentMapper.selectOwnedActive(userId, agentId);
        if (workflowBindingMapper.selectAllActive(agentId).stream()
                .noneMatch(binding -> bindId.equals(binding.getId()))) {
            return bindingRevision(current, false);
        }
        workflowBindingMapper.softDeleteOne(agentId, bindId);
        return bumpBindingRevision(userId, agentId);
    }

    private void requireAgent(Long userId, Long agentId) {
        if (agentMapper.selectOwnedActive(userId, agentId) == null) throw new BusinessException(ErrorCode.NOT_FOUND);
    }

@Override
    public List<PluginBindingVO> getPluginBindings(Long userId, Long agentId) {
        requireAgent(userId, agentId);
        return agentPluginBindingMapper.selectAllActiveByAgentId(agentId).stream()
                .map(e -> new PluginBindingVO(
                        e.getId().toString(), agentId.toString(), e.getPluginId().toString(),
                        e.getEnabled(), e.getConfigJson(), e.getSortOrder(), cn(e.getCreatedAt())))
                .toList();
    }

    @Override
    @Transactional
    public AgentRevisionVO savePluginBindings(
            Long userId, Long agentId, SavePluginBindingsRequestDTO request) {
        requireAgent(userId, agentId);
        for (var item : request.items()) {
            Long pluginId = parseId(item.pluginId(), "pluginId");
            PluginEntity plugin = pluginMapper.selectById(pluginId);
            if (plugin == null || !"active".equalsIgnoreCase(plugin.getStatus()) || plugin.getDeletedAt() != null) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "插件不存在或不可用");
            }
        }
        AgentEntity current = agentMapper.selectOwnedActive(userId, agentId);
        if (!pluginBindingsChanged(agentId, request)) {
            return bindingRevision(current, false);
        }
        agentPluginBindingMapper.softDeleteActiveByAgentId(agentId);
        for (var item : request.items()) {
            Long pluginId = parseId(item.pluginId(), "pluginId");
            var entity = agentPluginBindingMapper.selectAny(agentId, pluginId);
            if (entity == null) {
                entity = new com.minicoze.server.agent.entity.AgentPluginBindingEntity();
                entity.setAgentId(agentId);
                entity.setPluginId(pluginId);
            }
            // created_by 是绑定归属的唯一凭据（V1.6.4 补的列），落库时必须写当前用户
            entity.setCreatedBy(userId);
            entity.setEnabled(item.enabled() == null || item.enabled());
            entity.setConfigJson(item.configJson());
            entity.setSortOrder(item.sortOrder() == null ? 0 : item.sortOrder());
            if (entity.getId() == null) {
                agentPluginBindingMapper.insert(entity);
            } else {
                agentPluginBindingMapper.revive(entity);
            }
        }
        return bumpBindingRevision(userId, agentId);
    }

    private AgentRevisionVO bumpBindingRevision(Long userId, Long agentId) {
        AgentEntity current = agentMapper.selectOwnedActive(userId, agentId);
        if (current == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        if (agentMapper.bumpRevision(userId, agentId, current.getRevision()) != 1) {
            throw new BusinessException(ErrorCode.AGENT_DRAFT_CONFLICT);
        }
        current.setRevision(current.getRevision() + 1);
        return bindingRevision(current, true);
    }

    private AgentRevisionVO bindingRevision(AgentEntity agent, boolean changed) {
        return new AgentRevisionVO(Long.toString(agent.getRevision()), changed, hasUnpublishedChanges(agent));
    }

    private boolean knowledgeBindingsChanged(Long agentId, SaveKnowledgeBindingsRequestDTO request) {
        List<Map<String, Object>> expected = request.items().stream().map(item -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("id", parseId(item.knowledgeBaseId(), "knowledgeBaseId"));
            value.put("enabled", item.enabled() == null || item.enabled());
            value.put("topK", item.topK());
            value.put("scoreThreshold", normalizeDecimal(item.scoreThreshold()));
            return value;
        }).sorted(java.util.Comparator.comparing(v -> String.valueOf(v.get("id")))).toList();
        List<Map<String, Object>> actual = kbBindingMapper.selectAllActive(agentId).stream().map(binding -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("id", binding.getKnowledgeBaseId());
            value.put("enabled", binding.getEnabled());
            value.put("topK", binding.getTopK());
            value.put("scoreThreshold", normalizeDecimal(binding.getScoreThreshold()));
            return value;
        }).sorted(java.util.Comparator.comparing(v -> String.valueOf(v.get("id")))).toList();
        return !Objects.equals(expected, actual);
    }

    private boolean workflowBindingsChanged(Long agentId, SaveWorkflowBindingsRequestDTO request) {
        List<Map<String, Object>> expected = request.items().stream().map(item -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("id", parseId(item.workflowId(), "workflowId"));
            value.put("enabled", item.enabled() == null || item.enabled());
            value.put("configJson", item.configJson());
            return value;
        }).sorted(java.util.Comparator.comparing(v -> String.valueOf(v.get("id")))).toList();
        List<Map<String, Object>> actual = workflowBindingMapper.selectAllActive(agentId).stream().map(binding -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("id", binding.getWorkflowId());
            value.put("enabled", binding.getEnabled());
            value.put("configJson", binding.getConfigJson());
            return value;
        }).sorted(java.util.Comparator.comparing(v -> String.valueOf(v.get("id")))).toList();
        return !Objects.equals(expected, actual);
    }

    private boolean pluginBindingsChanged(Long agentId, SavePluginBindingsRequestDTO request) {
        List<Map<String, Object>> expected = request.items().stream().map(item -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("id", parseId(item.pluginId(), "pluginId"));
            value.put("enabled", item.enabled() == null || item.enabled());
            value.put("configJson", item.configJson());
            value.put("sortOrder", item.sortOrder() == null ? 0 : item.sortOrder());
            return value;
        }).sorted(java.util.Comparator.comparing(v -> String.valueOf(v.get("sortOrder")) + ":" + v.get("id"))).toList();
        List<Map<String, Object>> actual = agentPluginBindingMapper.selectAllActiveByAgentId(agentId).stream().map(binding -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("id", binding.getPluginId());
            value.put("enabled", binding.getEnabled());
            value.put("configJson", binding.getConfigJson());
            value.put("sortOrder", binding.getSortOrder() == null ? 0 : binding.getSortOrder());
            return value;
        }).sorted(java.util.Comparator.comparing(v -> String.valueOf(v.get("sortOrder")) + ":" + v.get("id"))).toList();
        return !Objects.equals(expected, actual);
    }

    private java.math.BigDecimal normalizeDecimal(java.math.BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros();
    }

    @Override
    public AgentRevisionVO deletePluginBinding(Long userId, Long agentId, Long pluginId) {
        requireAgent(userId, agentId);
        AgentEntity current = agentMapper.selectOwnedActive(userId, agentId);
        if (agentPluginBindingMapper.selectAllActiveByAgentId(agentId).stream()
                .noneMatch(binding -> pluginId.equals(binding.getPluginId()))) {
            return bindingRevision(current, false);
        }
        agentPluginBindingMapper.softDeleteOne(agentId, pluginId);
        return bumpBindingRevision(userId, agentId);
    }

    @Override
    public AgentRuntimeConfigVO getRuntimeConfig(Long agentId, boolean isPreview) {
        return getRuntimeConfig(agentId, isPreview, null);
    }

    @Override
    public AgentRuntimeConfigVO getRuntimeConfig(Long agentId, boolean isPreview,
                                                 Long publishedVersionId) {
        AgentEntity agent = agentMapper.selectActiveById(agentId);
        if (agent == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        if (isPreview && publishedVersionId != null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "预览模式不能指定发布版本");
        }
        Long versionId = isPreview ? agent.getCurrentDraftId()
                : (publishedVersionId == null ? agent.getPublishedVersionId() : publishedVersionId);
        if (versionId == null) throw new BusinessException(ErrorCode.AGENT_NOT_PUBLISHED);
        AgentVersionEntity version = agentVersionMapper.selectByVersionId(agentId, versionId);
        if (version == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        if (!isPreview && !"PUBLISHED".equals(version.getVersionType())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "指定版本不是已发布版本");
        }
        List<Long> plugins;
        List<Long> kbs;
        List<Long> workflows;
        List<AgentBindingSnapshotVO> bindingSnapshots;
        if (isPreview) {
            plugins = agentPluginBindingMapper.selectActiveByAgentId(agentId).stream()
                    .map(AgentPluginBindingEntity::getPluginId).toList();
            kbs = kbBindingMapper.selectActive(agentId).stream()
                    .map(AgentKbBindingEntity::getKnowledgeBaseId).toList();
            workflows = workflowBindingMapper.selectActive(agentId).stream()
                    .map(AgentWorkflowBindingEntity::getWorkflowId).toList();
            bindingSnapshots = currentBindingSnapshotVOs(agentId);
        } else {
            AgentConfigSnapshotEntity snapshot = snapshotMapper.selectByAgentVersionId(versionId);
            if (snapshot == null || !Boolean.TRUE.equals(snapshot.getBindingSnapshotComplete())) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR,
                        "该发布版本缺少完整绑定快照，请重新发布 Agent");
            }
            List<AgentVersionBindingSnapshotEntity> frozen =
                    bindingSnapshotMapper.selectByVersion(agentId, versionId);
            plugins = frozen.stream().filter(e -> "PLUGIN".equals(e.getResourceType()) && Boolean.TRUE.equals(e.getEnabled()))
                    .sorted(java.util.Comparator.comparing(AgentVersionBindingSnapshotEntity::getSortOrder)
                            .thenComparing(AgentVersionBindingSnapshotEntity::getId))
                    .map(AgentVersionBindingSnapshotEntity::getResourceId).toList();
            kbs = frozen.stream().filter(e -> "KNOWLEDGE_BASE".equals(e.getResourceType()) && Boolean.TRUE.equals(e.getEnabled()))
                    .sorted(java.util.Comparator.comparing(AgentVersionBindingSnapshotEntity::getSortOrder)
                            .thenComparing(AgentVersionBindingSnapshotEntity::getId))
                    .map(AgentVersionBindingSnapshotEntity::getResourceId).toList();
            workflows = frozen.stream().filter(e -> "WORKFLOW".equals(e.getResourceType()) && Boolean.TRUE.equals(e.getEnabled()))
                    .sorted(java.util.Comparator.comparing(AgentVersionBindingSnapshotEntity::getSortOrder)
                            .thenComparing(AgentVersionBindingSnapshotEntity::getId))
                    .map(AgentVersionBindingSnapshotEntity::getResourceId).toList();
            bindingSnapshots = frozen.stream().map(this::toBindingSnapshotVO).toList();
        }
        try {
            return new AgentRuntimeConfigVO(
                    agentId.toString(), stringValue(agent.getCreatedBy()), versionId.toString(),
                    version.getSystemPrompt(),
                    version.getModelConfigId() == null ? null : version.getModelConfigId().toString(),
                    version.getModelProvider(), version.getModelName(),
                    version.getTemperature(), version.getTopP(), version.getMaxTokens(), version.getHistoryTurns(), version.getToolCallLimit(),
                    workflows, kbs, plugins, bindingSnapshots, stringValue(version.getVisionConfigId()));
        } catch (RuntimeException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "查询 Agent 运行配置失败");
        }
    }

    private AgentBindingSnapshotVO toBindingSnapshotVO(AgentVersionBindingSnapshotEntity row) {
        return new AgentBindingSnapshotVO(row.getResourceType(), stringValue(row.getResourceId()),
                row.getResourceVersion(), row.getEnabled(), row.getSortOrder(), row.getTopK(),
                row.getScoreThreshold(), row.getConfigJson());
    }

    private List<AgentBindingSnapshotVO> currentBindingSnapshotVOs(Long agentId) {
        List<AgentBindingSnapshotVO> result = new java.util.ArrayList<>();
        int order = 0;
        for (AgentPluginBindingEntity binding : agentPluginBindingMapper.selectAllActiveByAgentId(agentId)) {
            result.add(new AgentBindingSnapshotVO("PLUGIN", stringValue(binding.getPluginId()), null,
                    binding.getEnabled(), binding.getSortOrder() == null ? order : binding.getSortOrder(),
                    null, null, binding.getConfigJson()));
            order++;
        }
        order = 0;
        for (AgentKbBindingEntity binding : kbBindingMapper.selectAllActive(agentId)) {
            result.add(new AgentBindingSnapshotVO("KNOWLEDGE_BASE", stringValue(binding.getKnowledgeBaseId()), null,
                    binding.getEnabled(), order++, binding.getTopK(), binding.getScoreThreshold(), null));
        }
        order = 0;
        for (AgentWorkflowBindingEntity binding : workflowBindingMapper.selectAllActive(agentId)) {
            Integer workflowVersion = workflowVersionMapper.selectLatestVersionNo(binding.getWorkflowId());
            result.add(new AgentBindingSnapshotVO("WORKFLOW", stringValue(binding.getWorkflowId()),
                    workflowVersion == null ? null : workflowVersion.toString(), binding.getEnabled(), order++,
                    null, null, binding.getConfigJson()));
        }
        return List.copyOf(result);
    }

    @Override
    public List<Long> getEnabledPluginIds(Long agentId) {
        requireActiveAgent(agentId);
        return agentPluginBindingMapper.selectActiveByAgentId(agentId).stream()
                .map(AgentPluginBindingEntity::getPluginId).toList();
    }

    @Override
    public List<Long> getEnabledKnowledgeBaseIds(Long agentId) {
        requireActiveAgent(agentId);
        return kbBindingMapper.selectActive(agentId).stream()
                .map(AgentKbBindingEntity::getKnowledgeBaseId).toList();
    }

    @Override
    public List<Long> getEnabledWorkflowIds(Long agentId) {
        requireActiveAgent(agentId);
        return workflowBindingMapper.selectActive(agentId).stream()
                .map(AgentWorkflowBindingEntity::getWorkflowId).toList();
    }

    private void requireActiveAgent(Long agentId) {
        if (agentMapper.selectActiveById(agentId) == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
    }

    @Override
    @Transactional
    public PublishAgentVO publish(Long userId, Long agentId, PublishAgentRequestDTO request) {
        AgentEntity agent = agentMapper.selectOwnedActive(userId, agentId);
        if (agent == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        if (!agent.getRevision().equals(request.revision())) throw new BusinessException(ErrorCode.AGENT_DRAFT_CONFLICT);
        AgentVersionEntity draft = agentVersionMapper.selectDraft(agent.getCurrentDraftId(), agentId);
        if (draft == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        if (agent.getPublishedVersionId() != null && !hasUnpublishedChanges(agent)) {
            throw new BusinessException(ErrorCode.AGENT_NO_PUBLISHABLE_CHANGES);
        }
        validatePublishableBindings(userId, agentId);
        if (draft.getSystemPrompt() == null || draft.getSystemPrompt().isBlank()) throw new BusinessException(ErrorCode.PARAM_INVALID, "systemPrompt 不能为空");
        if (draft.getModelConfigId() == null) throw new BusinessException(ErrorCode.PARAM_INVALID, "modelConfigId 不能为空");
        ModelConfigVO model = requireActiveModel(draft.getModelConfigId(), userId);
        draft.setModelProvider(model.providerCode());
        draft.setModelName(model.modelName());
        if (draft.getVisionConfigId() != null) {
            requireActiveVisionModel(draft.getVisionConfigId(), userId);
        }
        int versionNo = agentVersionMapper.maxVersionNo(agentId) + 1;
        LocalDateTime publishedAt = LocalDateTime.now(CN);
        AgentVersionEntity published = new AgentVersionEntity();
        published.setAgentId(agentId); published.setVersionNo(versionNo); published.setVersionType("PUBLISHED");
        published.setSystemPrompt(draft.getSystemPrompt()); published.setWelcomeMessage(draft.getWelcomeMessage());
        published.setModelConfigId(draft.getModelConfigId()); published.setModelProvider(draft.getModelProvider()); published.setModelName(draft.getModelName());
        published.setTemperature(draft.getTemperature());
        published.setTopP(draft.getTopP());
        published.setMaxTokens(draft.getMaxTokens());
        published.setHistoryTurns(draft.getHistoryTurns());
        published.setToolCallLimit(draft.getToolCallLimit());
        published.setVisionConfigId(draft.getVisionConfigId());
        published.setCreatedBy(userId); published.setPublishedAt(publishedAt); agentVersionMapper.insert(published);
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("systemPrompt", published.getSystemPrompt());
        config.put("welcomeMessage", published.getWelcomeMessage());
        config.put("modelConfigId", published.getModelConfigId());
        config.put("modelProvider", published.getModelProvider());
        config.put("modelName", published.getModelName());
        config.put("temperature", published.getTemperature());
        config.put("topP", published.getTopP());
        config.put("maxTokens", published.getMaxTokens());
        config.put("historyTurns", published.getHistoryTurns());
        config.put("toolCallLimit", published.getToolCallLimit());
        config.put("visionConfigId", published.getVisionConfigId());
        List<Map<String, Object>> bindingSnapshot = captureBindingSnapshot(agentId, published.getId());
        config.put("bindings", bindingSnapshot);
        AgentConfigSnapshotEntity snapshot = new AgentConfigSnapshotEntity();
        snapshot.setAgentId(agentId);
        snapshot.setAgentVersionId(published.getId());
        snapshot.setConfigJson(config);
        snapshot.setConfigHash(sha256(config.toString()));
        snapshot.setBindingSnapshotFormat(1);
        snapshot.setBindingSnapshotComplete(true);
        snapshotMapper.insert(snapshot);
        if (agentMapper.publish(userId, agentId, published.getId(), request.revision()) != 1) throw new BusinessException(ErrorCode.AGENT_DRAFT_CONFLICT);
        return new PublishAgentVO(agentId.toString(), published.getId().toString(), versionNo,
                "PUBLISHED", cn(publishedAt), Long.toString(request.revision() + 1));
    }

    private void validatePublishableBindings(Long userId, Long agentId) {
        for (AgentKbBindingEntity binding : kbBindingMapper.selectAllActive(agentId)) {
            if (!Boolean.TRUE.equals(binding.getEnabled())) continue;
            KnowledgeBaseEntity kb = knowledgeBaseMapper.selectById(binding.getKnowledgeBaseId());
            if (kb == null || !userId.equals(kb.getCreatedBy())
                    || !"ACTIVE".equalsIgnoreCase(kb.getStatus()) || kb.getDeletedAt() != null) {
                throw new BusinessException(ErrorCode.PUBLISH_BLOCKED_BY_KB,
                        "发布被阻断：启用中的知识库不可用");
            }
        }
        for (AgentPluginBindingEntity binding : agentPluginBindingMapper.selectAllActiveByAgentId(agentId)) {
            if (!Boolean.TRUE.equals(binding.getEnabled())) continue;
            PluginEntity plugin = pluginMapper.selectById(binding.getPluginId());
            if (plugin == null || !"active".equalsIgnoreCase(plugin.getStatus()) || plugin.getDeletedAt() != null) {
                throw new BusinessException(ErrorCode.PUBLISH_BLOCKED_BY_PLUGIN,
                        "发布被阻断：启用中的插件不可用");
            }
        }
        for (AgentWorkflowBindingEntity binding : workflowBindingMapper.selectAllActive(agentId)) {
            if (!Boolean.TRUE.equals(binding.getEnabled())) continue;
            WorkflowEntity workflow = workflowMapper.selectById(binding.getWorkflowId());
            if (workflow == null || !"active".equalsIgnoreCase(workflow.getStatus()) || workflow.getDeletedAt() != null) {
                throw new BusinessException(ErrorCode.PUBLISH_BLOCKED_BY_WORKFLOW,
                        "发布被阻断：启用中的工作流不可用");
            }
        }
    }

    /** 在发布事务内固化三类绑定；正式运行只读取这些行，不回查当前草稿绑定。 */
    private List<Map<String, Object>> captureBindingSnapshot(Long agentId, Long agentVersionId) {
        List<Map<String, Object>> result = new java.util.ArrayList<>();
        int order = 0;
        for (AgentPluginBindingEntity binding : agentPluginBindingMapper.selectAllActiveByAgentId(agentId)) {
            AgentVersionBindingSnapshotEntity row = new AgentVersionBindingSnapshotEntity();
            row.setAgentId(agentId); row.setAgentVersionId(agentVersionId);
            row.setResourceType("PLUGIN"); row.setResourceId(binding.getPluginId());
            row.setEnabled(binding.getEnabled()); row.setSortOrder(binding.getSortOrder() == null ? order : binding.getSortOrder());
            row.setConfigJson(binding.getConfigJson());
            bindingSnapshotMapper.insert(row);
            result.add(bindingSnapshotData(row));
            order++;
        }
        order = 0;
        for (AgentKbBindingEntity binding : kbBindingMapper.selectAllActive(agentId)) {
            AgentVersionBindingSnapshotEntity row = new AgentVersionBindingSnapshotEntity();
            row.setAgentId(agentId); row.setAgentVersionId(agentVersionId);
            row.setResourceType("KNOWLEDGE_BASE"); row.setResourceId(binding.getKnowledgeBaseId());
            row.setEnabled(binding.getEnabled()); row.setSortOrder(order++);
            row.setTopK(binding.getTopK()); row.setScoreThreshold(binding.getScoreThreshold());
            bindingSnapshotMapper.insert(row);
            result.add(bindingSnapshotData(row));
        }
        order = 0;
        for (AgentWorkflowBindingEntity binding : workflowBindingMapper.selectAllActive(agentId)) {
            AgentVersionBindingSnapshotEntity row = new AgentVersionBindingSnapshotEntity();
            row.setAgentId(agentId); row.setAgentVersionId(agentVersionId);
            row.setResourceType("WORKFLOW"); row.setResourceId(binding.getWorkflowId());
            row.setResourceVersion(java.util.Optional.ofNullable(
                    workflowVersionMapper.selectLatestVersionNo(binding.getWorkflowId()))
                    .map(String::valueOf).orElse(null));
            row.setEnabled(binding.getEnabled()); row.setSortOrder(order++);
            row.setConfigJson(binding.getConfigJson());
            bindingSnapshotMapper.insert(row);
            result.add(bindingSnapshotData(row));
        }
        return result;
    }

    private Map<String, Object> bindingSnapshotData(AgentVersionBindingSnapshotEntity row) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("resourceType", row.getResourceType());
        data.put("resourceId", row.getResourceId());
        data.put("resourceVersion", row.getResourceVersion());
        data.put("enabled", row.getEnabled());
        data.put("sortOrder", row.getSortOrder());
        data.put("topK", row.getTopK());
        data.put("scoreThreshold", row.getScoreThreshold());
        data.put("configJson", row.getConfigJson());
        return data;
    }

/** DB 是无时区 TIMESTAMP，统一按东八区解释（中国无夏令时） */
    private static final ZoneOffset CN = ZoneOffset.ofHours(8);

    private static OffsetDateTime cn(LocalDateTime value) {
        return value == null ? null : OffsetDateTime.of(value, CN);
    }

    private String sha256(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte b : hash) {
                out.append(String.format("%02x", b));
            }
            return out.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("无法生成配置哈希", ex);
        }
    }

    private ModelConfigVO requireActiveModel(Long modelConfigId, Long viewerId) {
        ModelConfigVO model = modelConfigService.detail(modelConfigId, viewerId);
        if (model == null || !"active".equalsIgnoreCase(model.status())) {
            throw new BusinessException(ErrorCode.MODEL_STATUS_ILLEGAL);
        }
        return model;
    }

    private boolean sameConfiguration(AgentEntity agent, AgentVersionEntity draft,
                                      SaveAgentConfigurationRequestDTO request,
                                      String name, String description, String avatarUrl,
                                      String systemPrompt, String welcomeMessage) {
        return Objects.equals(agent.getName(), name)
                && Objects.equals(agent.getDescription(), description)
                && Objects.equals(agent.getAvatarUrl(), avatarUrl)
                && Objects.equals(draft.getSystemPrompt(), systemPrompt)
                && Objects.equals(draft.getWelcomeMessage(), welcomeMessage)
                && Objects.equals(draft.getModelConfigId(), request.modelConfigId())
                && Objects.equals(draft.getVisionConfigId(), request.visionConfigId())
                && sameDecimalOrDefault(draft.getTemperature(), request.temperature(), new java.math.BigDecimal("0.7"))
                && sameDecimalOrDefault(draft.getTopP(), request.topP(), java.math.BigDecimal.ONE)
                && sameIntegerOrDefault(draft.getMaxTokens(), request.maxTokens(), 1024)
                && sameIntegerOrDefault(draft.getHistoryTurns(), request.historyTurns(), 10)
                && sameIntegerOrDefault(draft.getToolCallLimit(), request.toolCallLimit(), 3);
    }

    private boolean sameDecimalOrDefault(java.math.BigDecimal current,
                                         java.math.BigDecimal requested,
                                         java.math.BigDecimal defaultValue) {
        java.math.BigDecimal effectiveCurrent = current == null ? defaultValue : current;
        java.math.BigDecimal effectiveRequested = requested == null ? defaultValue : requested;
        return effectiveCurrent.compareTo(effectiveRequested) == 0;
    }

    private boolean sameIntegerOrDefault(Integer current, Integer requested, int defaultValue) {
        return Objects.equals(current == null ? defaultValue : current,
                requested == null ? defaultValue : requested);
    }

    private AgentDraftVO toDraftVO(AgentEntity agent, AgentVersionEntity draft) {
        return new AgentDraftVO(
                stringValue(agent.getId()), stringValue(draft.getId()), stringValue(agent.getRevision()),
                draft.getSystemPrompt(), draft.getWelcomeMessage(),
                stringValue(draft.getModelConfigId()), draft.getModelProvider(), draft.getModelName(),
                draft.getTemperature(), draft.getTopP(), draft.getMaxTokens(), draft.getHistoryTurns(),
                draft.getToolCallLimit(), stringValue(draft.getVisionConfigId()));
    }

    private void requireActiveVisionModel(Long visionConfigId, Long viewerId) {
        ModelConfigVO model = requireActiveModel(visionConfigId, viewerId);
        if (!"vision".equalsIgnoreCase(model.modelType())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "所选模型不是视觉理解类型，请重新选择");
        }
    }

    @Override
    @Transactional
    public void delete(Long userId, Long agentId) {
        // 条件更新同时完成归属校验与软删除，影响行数为 0 表示不存在、不属于当前用户或已删除
        if (agentMapper.softDeleteOwned(userId, agentId) != 1) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        // 插件绑定随 Agent 一起软删除，删除后运行链路按 agent_id 取不到有效绑定
        agentPluginBindingMapper.softDeleteActiveByAgentId(agentId);
        kbBindingMapper.softDeleteByAgent(agentId);
        workflowBindingMapper.softDeleteByAgent(agentId);

        /*
          会话历史一并移入回收站。

          此前漏了这步：Agent 删掉后 conversation.agent_id 指向一条已删除的行，
          用户侧历史列表按 agentId 查全是孤儿会话 —— 既打不开（agent 没了）
          又不会自己消失。实测一个 Agent 名下能堆 19 个。

          放在 agent 软删之后：先确认归属与删除成功，再动子资源。
          与上面三张绑定表同事务，任何一步失败整体回滚。
          用软删而非物理删除：Agent 本身是软删，两者对等，误删还能恢复。

          端口缺席（会话模块未接入）时跳过，不让删 Agent 因此失败。
        */
        AgentConversationCleaner cleaner = conversationCleaner.getIfAvailable();
        if (cleaner != null) {
            int moved = cleaner.moveConversationsToRecycleBin(agentId, userId);
            log.info("[agent] 删除 Agent 时已移入回收站的会话数={} agentId={}", moved, agentId);
        }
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
                hasUnpublishedChanges(agent),
                stringValue(agent.getCreatedBy()),
                cn(agent.getCreatedAt()),
                cn(agent.getUpdatedAt()));
    }

    /** 比较完整草稿配置与发布快照，不能用 revision 或前端表单状态代替。 */
    private boolean hasUnpublishedChanges(AgentEntity agent) {
        if (agent.getPublishedVersionId() == null) return true;
        AgentConfigSnapshotEntity published = snapshotMapper.selectByAgentVersionId(agent.getPublishedVersionId());
        AgentVersionEntity draft = agentVersionMapper.selectByVersionId(agent.getId(), agent.getCurrentDraftId());
        if (published == null || draft == null || published.getConfigHash() == null) return true;
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("systemPrompt", draft.getSystemPrompt());
        config.put("welcomeMessage", draft.getWelcomeMessage());
        config.put("modelConfigId", draft.getModelConfigId());
        config.put("modelProvider", draft.getModelProvider());
        config.put("modelName", draft.getModelName());
        config.put("temperature", draft.getTemperature());
        config.put("topP", draft.getTopP());
        config.put("maxTokens", draft.getMaxTokens());
        config.put("historyTurns", draft.getHistoryTurns());
        config.put("toolCallLimit", draft.getToolCallLimit());
        config.put("visionConfigId", draft.getVisionConfigId());
        config.put("bindings", currentBindingSnapshotData(agent.getId()));
        return !Objects.equals(published.getConfigHash(), sha256(config.toString()));
    }

    private List<Map<String, Object>> currentBindingSnapshotData(Long agentId) {
        return currentBindingSnapshotVOs(agentId).stream().map(binding -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("resourceType", binding.resourceType());
            value.put("resourceId", binding.resourceId() == null ? null : Long.valueOf(binding.resourceId()));
            value.put("resourceVersion", binding.resourceVersion());
            value.put("enabled", binding.enabled());
            value.put("sortOrder", binding.sortOrder());
            value.put("topK", binding.topK());
            value.put("scoreThreshold", binding.scoreThreshold());
            value.put("configJson", binding.configJson());
            return value;
        }).toList();
    }

    private AgentListItemVO toListItem(AgentEntity agent) {
        return new AgentListItemVO(
                stringValue(agent.getId()),
                agent.getName(),
                agent.getDescription(),
                agent.getAvatarUrl(),
                agent.getStatus(),
                stringValue(agent.getRevision()),
                cn(agent.getCreatedAt()),
                cn(agent.getUpdatedAt()));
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

    private Long parseId(String value, String fieldName) {
        try {
            if (value == null || value.isBlank()) throw new NumberFormatException();
            return Long.valueOf(value);
        } catch (NumberFormatException ex) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, fieldName + " 格式非法");
        }
    }
}
