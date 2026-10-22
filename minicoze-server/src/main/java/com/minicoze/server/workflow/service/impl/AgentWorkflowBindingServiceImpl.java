package com.minicoze.server.workflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.BizException;
import com.minicoze.server.dto.BindWorkflowRequestDTO;
import com.minicoze.server.dto.UpdateBindingRequestDTO;
import com.minicoze.server.workflow.entity.AgentWorkflowBindingEntity;
import com.minicoze.server.workflow.entity.WorkflowEntity;
import com.minicoze.server.workflow.mapper.AgentWorkflowBindingMapper;
import com.minicoze.server.workflow.mapper.WorkflowMapper;
import com.minicoze.server.workflow.service.AgentWorkflowBindingService;
import com.minicoze.server.vo.BindingVO;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class AgentWorkflowBindingServiceImpl implements AgentWorkflowBindingService {

    private final AgentWorkflowBindingMapper bindingMapper;
    private final WorkflowMapper workflowMapper;
    private final ObjectMapper objectMapper;

    public AgentWorkflowBindingServiceImpl(AgentWorkflowBindingMapper bindingMapper,
                                           WorkflowMapper workflowMapper,
                                           ObjectMapper objectMapper) {
        this.bindingMapper = bindingMapper;
        this.workflowMapper = workflowMapper;
        this.objectMapper = objectMapper;
    }

    @Override
    public BindingVO bindWorkflow(BindWorkflowRequestDTO request) {
        Long agentId = parseId(request.getAgentId());
        Long workflowId = parseId(request.getWorkflowId());

        // 1. 校验工作流是否存在
        WorkflowEntity workflow = workflowMapper.selectById(workflowId);
        if (workflow == null || workflow.getDeletedAt() != null) {
            throw new BizException(40400, "工作流不存在");
        }

        // 2. 校验是否已经绑定过（有效记录）
        Long count = bindingMapper.selectCount(
                new LambdaQueryWrapper<AgentWorkflowBindingEntity>()
                        .eq(AgentWorkflowBindingEntity::getAgentId, agentId)
                        .eq(AgentWorkflowBindingEntity::getWorkflowId, workflowId)
                        .isNull(AgentWorkflowBindingEntity::getDeletedAt)
        );
        if (count > 0) {
            throw new BizException(40901, "该 Agent 已绑定此工作流，请勿重复绑定");
        }

        // 3. 组装实体并插入
        AgentWorkflowBindingEntity entity = new AgentWorkflowBindingEntity();
        entity.setAgentId(agentId);
        entity.setWorkflowId(workflowId);
        entity.setEnabled(request.getEnabled() != null ? request.getEnabled() : true);
        entity.setConfigJson(request.getConfigJson() != null ? request.getConfigJson().toString() : null);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());

        bindingMapper.insert(entity);

        return toVO(entity, workflow.getName());
    }

    @Override
    public void updateBinding(String bindId, UpdateBindingRequestDTO request) {
        AgentWorkflowBindingEntity entity = getEntityOrThrow(bindId);

        if (request.getEnabled() != null) {
            entity.setEnabled(request.getEnabled());
        }
        if (request.getConfigJson() != null) {
            entity.setConfigJson(request.getConfigJson().toString());
        }
        entity.setUpdatedAt(LocalDateTime.now());

        bindingMapper.updateById(entity);
    }

    @Override
    public void unbind(String bindId) {
        try {
            Long id = Long.valueOf(bindId);
            AgentWorkflowBindingEntity entity = bindingMapper.selectById(id);

            // 如果记录存在，且未删除，才执行软删
            if (entity != null && entity.getDeletedAt() == null) {
                entity.setDeletedAt(LocalDateTime.now());
                entity.setUpdatedAt(LocalDateTime.now());
                bindingMapper.updateById(entity);
            }
            // 如果记录不存在或已删除，直接静默成功，不抛异常
        } catch (NumberFormatException e) {
            // 捕获格式错误，例如前端传了 "abc"，也直接忽略，保证幂等
            System.out.println("解绑的 bindId 格式非法，已忽略: " + bindId);
        }
    }

    @Override
    public List<BindingVO> listBindingsByAgent(String agentId) {
        Long parsedAgentId = parseId(agentId);

        List<AgentWorkflowBindingEntity> list = bindingMapper.selectList(
                new LambdaQueryWrapper<AgentWorkflowBindingEntity>()
                        .eq(AgentWorkflowBindingEntity::getAgentId, parsedAgentId)
                        .isNull(AgentWorkflowBindingEntity::getDeletedAt)
                        .orderByDesc(AgentWorkflowBindingEntity::getCreatedAt)
        );

        if (list.isEmpty()) {
            return new ArrayList<>();
        }

        // 查出所有关联的工作流 ID，一次性把名字查出来
        List<Long> workflowIds = list.stream().map(AgentWorkflowBindingEntity::getWorkflowId).collect(Collectors.toList());
        List<WorkflowEntity> workflows = workflowMapper.selectBatchIds(workflowIds);

        // 构建 ID -> Name 的映射
        java.util.Map<Long, String> nameMap = workflows.stream()
                .collect(Collectors.toMap(WorkflowEntity::getId, WorkflowEntity::getName));

        return list.stream()
                .map(e -> toVO(e, nameMap.getOrDefault(e.getWorkflowId(), "未知工作流")))
                .collect(Collectors.toList());
    }

    @Override
    public List<BindingVO> listAgentsByWorkflow(String workflowId) {
        Long parsedWorkflowId = parseId(workflowId);

        // 查询工作流是否存在
        WorkflowEntity workflow = workflowMapper.selectById(parsedWorkflowId);
        String wfName = (workflow != null) ? workflow.getName() : "未知工作流";

        List<AgentWorkflowBindingEntity> list = bindingMapper.selectList(
                new LambdaQueryWrapper<AgentWorkflowBindingEntity>()
                        .eq(AgentWorkflowBindingEntity::getWorkflowId, parsedWorkflowId)
                        .isNull(AgentWorkflowBindingEntity::getDeletedAt)
        );

        return list.stream()
                .map(e -> toVO(e, wfName))
                .collect(Collectors.toList());
    }

    // ================= 私有辅助方法 =================

    private AgentWorkflowBindingEntity getEntityOrThrow(String bindId) {
        Long id = parseId(bindId);
        AgentWorkflowBindingEntity entity = bindingMapper.selectById(id);
        if (entity == null || entity.getDeletedAt() != null) {
            throw new BizException(40400, "绑定记录不存在");
        }
        return entity;
    }

    private Long parseId(String idStr) {
        try {
            return Long.valueOf(idStr);
        } catch (NumberFormatException e) {
            throw new BizException(40000, "无效的 ID 格式");
        }
    }

    private BindingVO toVO(AgentWorkflowBindingEntity entity, String workflowName) {
        JsonNode configNode = null;
        if (entity.getConfigJson() != null) {
            try {
                configNode = objectMapper.readTree(entity.getConfigJson());
            } catch (Exception ignored) {}
        }

        return new BindingVO(
                String.valueOf(entity.getId()),
                String.valueOf(entity.getAgentId()),
                String.valueOf(entity.getWorkflowId()),
                workflowName,
                entity.getEnabled(),
                configNode,
                entity.getCreatedAt()
        );
    }
}