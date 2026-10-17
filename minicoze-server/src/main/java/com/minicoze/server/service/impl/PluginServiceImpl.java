package com.minicoze.server.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.BizException;
import com.minicoze.server.dto.CreatePluginRequestDTO;
import com.minicoze.server.dto.CreatePluginToolRequestDTO;
import com.minicoze.server.dto.TestToolRequestDTO;
import com.minicoze.server.entity.PluginEntity;
import com.minicoze.server.entity.PluginToolEntity;
import com.minicoze.server.mapper.PluginMapper;
import com.minicoze.server.mapper.PluginToolMapper;
import com.minicoze.server.service.PluginService;
import com.minicoze.server.vo.PluginDetailVO;
import com.minicoze.server.vo.PluginToolVO;
import com.minicoze.server.vo.PluginVO;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class PluginServiceImpl implements PluginService {

    private final PluginMapper pluginMapper;
    private final PluginToolMapper toolMapper;
    private final ObjectMapper objectMapper;

    public PluginServiceImpl(PluginMapper pluginMapper, PluginToolMapper toolMapper, ObjectMapper objectMapper) {
        this.pluginMapper = pluginMapper;
        this.toolMapper = toolMapper;
        this.objectMapper = objectMapper;
    }

    @Override
    public PluginDetailVO createPlugin(CreatePluginRequestDTO request) {
        // 1. 校验 code 唯一（软删也算）
        Long count = pluginMapper.selectCount(
                new LambdaQueryWrapper<PluginEntity>().eq(PluginEntity::getCode, request.getCode())
        );
        if (count > 0) {
            throw new BizException(40901, "插件 code 已存在");
        }

        // 2. 组装实体
        PluginEntity entity = new PluginEntity();
        entity.setName(request.getName());
        entity.setCode(request.getCode());
        entity.setDescription(request.getDescription());
        entity.setIcon(request.getIcon());
        entity.setType("builtin"); // MVP 默认内置
        entity.setStatus("active"); // 默认启用
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());

        pluginMapper.insert(entity);

        return toDetailVO(entity, List.of());
    }

    @Override
    public List<PluginVO> listPlugins(String keyword) {
        LambdaQueryWrapper<PluginEntity> wrapper = new LambdaQueryWrapper<PluginEntity>()
                .isNull(PluginEntity::getDeletedAt)
                .orderByDesc(PluginEntity::getCreatedAt);

        if (keyword != null && !keyword.trim().isEmpty()) {
            wrapper.like(PluginEntity::getName, keyword.trim());
        }

        List<PluginEntity> list = pluginMapper.selectList(wrapper);
        return list.stream().map(this::toVO).collect(Collectors.toList());
    }

    @Override
    public PluginDetailVO getPluginDetail(String pluginId) {
        Long id = parseId(pluginId);
        PluginEntity entity = pluginMapper.selectById(id);
        if (entity == null || entity.getDeletedAt() != null) {
            throw new BizException(40400, "插件不存在");
        }

        // 查下属工具
        List<PluginToolEntity> tools = toolMapper.selectList(
                new LambdaQueryWrapper<PluginToolEntity>()
                        .eq(PluginToolEntity::getPluginId, id)
                        .isNull(PluginToolEntity::getDeletedAt)
                        .orderByAsc(PluginToolEntity::getCreatedAt)
        );

        return toDetailVO(entity, tools);
    }

    @Override
    public PluginDetailVO addTool(String pluginId, CreatePluginToolRequestDTO request) {
        Long pId = parseId(pluginId);
        PluginEntity plugin = pluginMapper.selectById(pId);
        if (plugin == null || plugin.getDeletedAt() != null) {
            throw new BizException(40400, "插件不存在");
        }

        // 校验同插件下 code 唯一（软删也算）
        Long count = toolMapper.selectCount(
                new LambdaQueryWrapper<PluginToolEntity>()
                        .eq(PluginToolEntity::getPluginId, pId)
                        .eq(PluginToolEntity::getCode, request.getCode())
        );
        if (count > 0) {
            throw new BizException(40901, "该插件下工具 code 已存在");
        }

        PluginToolEntity tool = new PluginToolEntity();
        tool.setPluginId(pId);
        tool.setName(request.getName());
        tool.setCode(request.getCode());
        tool.setDescription(request.getDescription());
        tool.setParameters(request.getParameters() != null ? request.getParameters().toString() : "{}");
        tool.setOutputSchema(request.getOutputSchema() != null ? request.getOutputSchema().toString() : null);
        tool.setStatus("active");
        tool.setCreatedAt(LocalDateTime.now());
        tool.setUpdatedAt(LocalDateTime.now());

        toolMapper.insert(tool);

        // 重新查一遍所有工具返回
        return getPluginDetail(pluginId);
    }

    @Override
    public Map<String, Object> testTool(String pluginId, String toolId, TestToolRequestDTO request) {
        Long pId = parseId(pluginId);
        Long tId = parseId(toolId);

        PluginToolEntity tool = toolMapper.selectById(tId);
        if (tool == null || !tool.getPluginId().equals(pId) || tool.getDeletedAt() != null) {
            throw new BizException(40400, "工具不存在或不属于该插件");
        }

        // TODO: 这里后续要替换为调用 Python 执行器
        // 现在是 Mock 返回，用于前端联调
        Map<String, Object> mockResult = new HashMap<>();
        mockResult.put("toolCallId", "tc_test_" + System.currentTimeMillis());
        mockResult.put("success", true);

        // 把用户传的 args 直接返回，假装执行成功
        Map<String, Object> data = new HashMap<>();
        if (request.getArgs() != null && request.getArgs().isObject()) {
            data = objectMapper.convertValue(request.getArgs(), Map.class);
        }
        mockResult.put("data", data);
        mockResult.put("error", null);
        mockResult.put("durationMs", 85);

        return mockResult;
    }

    // ================= 辅助方法 =================

    private Long parseId(String idStr) {
        try {
            return Long.valueOf(idStr);
        } catch (NumberFormatException e) {
            throw new BizException(40000, "无效的 ID 格式");
        }
    }

    private PluginVO toVO(PluginEntity entity) {
        return new PluginVO(
                String.valueOf(entity.getId()),
                entity.getName(),
                entity.getCode(),
                entity.getDescription(),
                entity.getIcon(),
                entity.getType(),
                entity.getStatus(),
                entity.getCreatedAt()
        );
    }

    private PluginDetailVO toDetailVO(PluginEntity entity, List<PluginToolEntity> tools) {
        List<PluginToolVO> toolVOs = tools.stream().map(t -> {
            JsonNode params = null;
            JsonNode outSchema = null;
            try {
                if (t.getParameters() != null) params = objectMapper.readTree(t.getParameters());
                if (t.getOutputSchema() != null) outSchema = objectMapper.readTree(t.getOutputSchema());
            } catch (Exception ignored) {}

            return new PluginToolVO(
                    String.valueOf(t.getId()),
                    String.valueOf(t.getPluginId()),
                    t.getName(),
                    t.getCode(),
                    t.getDescription(),
                    params,
                    outSchema,
                    t.getStatus()
            );
        }).collect(Collectors.toList());

        return new PluginDetailVO(
                String.valueOf(entity.getId()),
                entity.getName(),
                entity.getCode(),
                entity.getDescription(),
                entity.getIcon(),
                entity.getType(),
                entity.getStatus(),
                entity.getCreatedAt(),
                toolVOs
        );
    }
}