package com.minicoze.server.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.dto.BindingItemDTO;
import com.minicoze.server.knowledge.dto.BindingReplaceDTO;
import com.minicoze.server.knowledge.entity.AgentKbBindingEntity;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.mapper.AgentKbBindingMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.service.BindingService;
import com.minicoze.server.knowledge.support.Ids;
import com.minicoze.server.knowledge.vo.BindingSaveVO;
import com.minicoze.server.knowledge.vo.BindingVO;
import com.minicoze.server.security.CurrentUserHolder;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Agent 挂库实现（无版本体系，直接按 agent_id 绑定，保存即生效）。
 *
 * <p>幂等语义：PUT/POST 一律成功，不报 44004；重绑复用历史行（复活），
 * 部分唯一索引 uk_agent_kb_active 保证同一 (agent, kb) 只有一条有效行。
 */
@Service
public class BindingServiceImpl implements BindingService {

    private static final String MODE_MANAGEMENT = "management";
    private static final String MODE_RUNTIME = "runtime";

    private static final Logger log = LoggerFactory.getLogger(BindingServiceImpl.class);

    private final AgentKbBindingMapper bindingMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;


    public BindingServiceImpl(AgentKbBindingMapper bindingMapper,
                              KnowledgeBaseMapper knowledgeBaseMapper) {
        this.bindingMapper = bindingMapper;
        this.knowledgeBaseMapper = knowledgeBaseMapper;

    }

    @Override
    @Transactional
    public BindingSaveVO replaceAll(Long agentId, BindingReplaceDTO dto) {
        List<BindingItemDTO> items = dto.items();
        if (items == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "items 不能为空");
        }
        Set<Long> kbIds = new LinkedHashSet<>();
        for (BindingItemDTO item : items) {
            kbIds.add(Ids.parse(item.knowledgeBaseId(), "knowledgeBaseId"));
        }
        validateKbsExist(kbIds);

        cleanUpOwnBindings(agentId, kbIds);
        for (BindingItemDTO item : items) {
            upsert(agentId, item);
        }
        return new BindingSaveVO(Ids.str(agentId), items.size());
    }

    @Override
    @Transactional
    public BindingSaveVO addOne(Long agentId, BindingItemDTO dto) {
        Long kbId = Ids.parse(dto.knowledgeBaseId(), "knowledgeBaseId");
        validateKbsExist(List.of(kbId));
        upsert(agentId, dto);
        return new BindingSaveVO(Ids.str(agentId), 1);
    }

    @Override
    public List<BindingVO> list(Long agentId, String mode) {
        String normalizedMode = mode == null || mode.isBlank() ? MODE_MANAGEMENT : mode.trim();
        if (!MODE_MANAGEMENT.equals(normalizedMode) && !MODE_RUNTIME.equals(normalizedMode)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "mode 只能是 management 或 runtime");
        }
        // 先取当前用户再查库：未登录的请求先拿到 401，不要让「查得到但不是我的」和「查不到」
        // 两种响应的差别泄露绑定行的存在性。
        Long owner = currentOwner();
        List<AgentKbBindingEntity> bindings = bindingMapper.selectActiveByAgent(agentId);
        if (bindings.isEmpty()) {
            return List.of();
        }
        if (owner != null) {
            // 用户通道两种 mode 都按归属过滤：agent 归属尚未建模，agentId 由调用方给出，
            // 不过滤就能枚举他人绑定的知识库；内部服务通道没有用户身份（owner == null），
            // 豁免归属过滤，运行时检索要读到 agent 主人配置的绑定。
            bindings = bindings.stream()
                    .filter(b -> owner.equals(b.getCreatedBy()))
                    .toList();
            if (bindings.isEmpty()) {
                return List.of();
            }
        }
        List<Long> kbIds = bindings.stream().map(AgentKbBindingEntity::getKnowledgeBaseId).toList();
        Map<Long, KnowledgeBaseEntity> kbMap = knowledgeBaseMapper.selectBatchIds(kbIds).stream()
                .collect(Collectors.toMap(KnowledgeBaseEntity::getId, Function.identity(), (a, b) -> a));
        List<BindingVO> result = new ArrayList<>(bindings.size());
        for (AgentKbBindingEntity binding : bindings) {
            KnowledgeBaseEntity kb = kbMap.get(binding.getKnowledgeBaseId());
            boolean deleted = kb == null || kb.getDeletedAt() != null;
            boolean disabled = kb != null && kb.getDeletedAt() == null && !"ACTIVE".equals(kb.getStatus());
            boolean enabled = Boolean.TRUE.equals(binding.getEnabled());
            if (MODE_RUNTIME.equals(normalizedMode)) {
                if (!enabled || deleted || disabled) {
                    continue;
                }
                // runtime 模式只返回轻量字段（review/14 §3.3）
                result.add(new BindingVO(
                        Ids.str(binding.getKnowledgeBaseId()),
                        null,
                        true,
                        null,
                        null,
                        null,
                        binding.getTopK(),
                        binding.getScoreThreshold(),
                        binding.getCreatedAt()));
                continue;
            }
            // 已删除的库一律报 UNKNOWN（review/14 §3.3 响应样例）
            String status = (kb == null || kb.getDeletedAt() != null) ? "UNKNOWN" : kb.getStatus();
            String invalidReason = null;
            if (kb == null) {
                invalidReason = "KNOWLEDGE_BASE_NOT_FOUND";
            } else if (kb.getDeletedAt() != null) {
                invalidReason = "KNOWLEDGE_BASE_DELETED";
            } else if (disabled) {
                invalidReason = "KNOWLEDGE_BASE_DISABLED";
            }
            result.add(new BindingVO(
                    Ids.str(binding.getKnowledgeBaseId()),
                    kb == null ? null : kb.getName(),
                    enabled,
                    status,
                    deleted,
                    invalidReason,
                    binding.getTopK(),
                    binding.getScoreThreshold(),
                    binding.getCreatedAt()));
        }
        return result;
    }

    @Override
    @Transactional
    public void unbindOne(Long agentId, Long kbId) {
        // 先取当前用户再查库：未登录的请求先拿到 401，不要让「查得到/查不到」的差别
        // 泄露绑定行的存在性。顺序不可调换回去。
        Long owner = currentOwner();
        AgentKbBindingEntity existing = bindingMapper.selectAnyByAgentAndKb(agentId, kbId);
        if (existing != null && existing.getDeletedAt() == null) {
            // created_by 为 NULL 的历史行没有主人，视为无主绑定，任何用户通道都能解绑，
            // 否则这类行谁也解不掉，会变成死绑定
            if (owner != null && existing.getCreatedBy() != null && !owner.equals(existing.getCreatedBy())) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "无权解绑他人的知识库绑定");
            }
        }
        bindingMapper.softDeleteOne(agentId, kbId);
    }

    @Override
    @Transactional
    public void softDeleteByKb(Long kbId) {
        bindingMapper.softDeleteByKb(kbId);
    }

    /** 复用历史行（复活）优先，避免同一 (agent, kb) 产生多条历史垃圾行 */
    private void upsert(Long agentId, BindingItemDTO item) {
        Long kbId = Ids.parse(item.knowledgeBaseId(), "knowledgeBaseId");
        boolean enabled = item.enabled() == null || item.enabled();
        AgentKbBindingEntity existing = bindingMapper.selectAnyByAgentAndKb(agentId, kbId);
        if (existing != null) {
            reviveAndTakeOwnership(existing, enabled, item);
            return;
        }
        // 没有历史行：走 ON CONFLICT DO NOTHING 的裸插入。
        // 🔴 绝不能「先 insert 再 catch DuplicateKeyException」：PG 上约束冲突会把事务置为
        // aborted（SQLSTATE 25P02），catch 里再查就会炸，整个请求 500。
        int inserted = bindingMapper.insertIgnore(
                IdWorker.getId(), agentId, kbId, enabled, item.topK(), item.scoreThreshold(),
                CurrentUserHolder.requireUserId());
        if (inserted > 0) {
            return;
        }
        // 0 行 = 已有有效行（并发插入或本事务内重复挂）：重新取回并复活
        AgentKbBindingEntity concurrent = bindingMapper.selectAnyByAgentAndKb(agentId, kbId);
        if (concurrent != null) {
            log.warn("[knowledge] 挂库并发冲突，幂等复活 agentId={} kbId={}", agentId, kbId);
            reviveAndTakeOwnership(concurrent, enabled, item);
            return;
        }
        // 极窄窗口：有效行在两条语句之间被软删了。退回普通插入（非幂等），
        // 若仍冲突说明状态已经乱了，转业务异常而不是让 500 逃出去。
        AgentKbBindingEntity entity = new AgentKbBindingEntity();
        entity.setAgentId(agentId);
        entity.setKnowledgeBaseId(kbId);
        entity.setEnabled(enabled);
        entity.setTopK(item.topK());
        entity.setScoreThreshold(item.scoreThreshold());
        entity.setCreatedBy(CurrentUserHolder.requireUserId());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        try {
            bindingMapper.insert(entity);
        } catch (DuplicateKeyException e) {
            log.warn("[knowledge] 挂库冲突且无可复活行 agentId={} kbId={}", agentId, kbId, e);
            throw new BusinessException(ErrorCode.PARAM_INVALID, "绑定状态冲突，请重试");
        }
    }

    /** 复活历史行并把归属同步给当前操作人（复用行与并发行共用同一路径） */
    private void reviveAndTakeOwnership(AgentKbBindingEntity existing, boolean enabled, BindingItemDTO item) {
        bindingMapper.revive(existing.getId(), enabled, item.topK(), item.scoreThreshold());
        takeOwnership(existing);
    }

    /**
     * 复活/重绑时把绑定行归属同步给当前操作人。
     *
     * <p>历史行可能仍留在旧创建者名下（老数据、别人挂过后软删的行），不同步的话
     * 新主人既在管理页看不到这条绑定，也解不掉（40300），只有旧创建者能解。
     * 内部服务通道没有 userId，保持原归属不动。
     */
    private void takeOwnership(AgentKbBindingEntity existing) {
        Long owner = currentOwner();
        if (owner == null || owner.equals(existing.getCreatedBy())) {
            return;
        }
        bindingMapper.update(null, new UpdateWrapper<AgentKbBindingEntity>()
                .eq("id", existing.getId())
                .set("created_by", owner)
                .set("updated_at", LocalDateTime.now()));
    }

    /** 有效库查询（直接走本模块 Mapper，避免与 KnowledgeBaseService 循环依赖） */
    private List<KnowledgeBaseEntity> listActiveByIds(List<Long> kbIds) {
        if (kbIds.isEmpty()) {
            return List.of();
        }
        return knowledgeBaseMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<KnowledgeBaseEntity>()
                .in(KnowledgeBaseEntity::getId, kbIds)
                .isNull(KnowledgeBaseEntity::getDeletedAt)
                .eq(KnowledgeBaseEntity::getStatus, "ACTIVE"));
    }

    /**
     * 挂库校验：必须存在且 ACTIVE，且（用户通道）属于当前用户（否则 44001）。
     *
     * <p>取当前用户提到查库之前：未登录的请求先拿到 401，再谈库是否存在；
     * 否则「存在/不存在」会通过 401 与 44001 的差别反泄露库的存在性。顺序不可调换回去。
     */
    private void validateKbsExist(java.util.Collection<Long> kbIds) {
        if (kbIds == null || kbIds.isEmpty()) {
            return;
        }
        Long owner = currentOwner();
        List<Long> ids = new ArrayList<>(new LinkedHashSet<>(kbIds));
        List<KnowledgeBaseEntity> found = listActiveByIds(ids);
        if (found.size() != ids.size()) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND,
                    "知识库不存在、已停用或已删除");
        }
        if (owner == null) {
            // 内部服务通道没有 userId，豁免归属过滤（存在性/ACTIVE 校验已在上一步完成）
            return;
        }
        for (KnowledgeBaseEntity kb : found) {
            if (!owner.equals(kb.getCreatedBy())) {
                // 不区分「不存在」与「别人的」，避免泄露他人库的存在性
                throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在");
            }
        }
    }

    /** 内部服务通道豁免归属过滤（内部身份没有 userId） */
    private boolean ownerEnforced() {
        return !InternalCaller.isInternalService();
    }

    /** 当前用户通道的归属用户 id；内部服务通道返回 null（表示不校验归属） */
    private Long currentOwner() {
        return ownerEnforced() ? CurrentUserHolder.requireUserId() : null;
    }

    /**
     * 全量覆盖时只清理当前用户自己的绑定，避免误删他人挂到同一 Agent 上的库。
     * 内部服务通道没有归属概念，保持原有全量清理行为。
     */
    private void cleanUpOwnBindings(Long agentId, Set<Long> keepKbIds) {
        Long owner = currentOwner();
        if (owner == null) {
            if (keepKbIds.isEmpty()) {
                bindingMapper.softDeleteAllByAgent(agentId);
            } else {
                bindingMapper.softDeleteByAgentExcluding(agentId, new ArrayList<>(keepKbIds));
            }
            return;
        }
        for (AgentKbBindingEntity binding : bindingMapper.selectActiveByAgent(agentId)) {
            if (!owner.equals(binding.getCreatedBy())) {
                continue;
            }
            if (!keepKbIds.contains(binding.getKnowledgeBaseId())) {
                bindingMapper.softDeleteOne(agentId, binding.getKnowledgeBaseId());
            }
        }
    }
}