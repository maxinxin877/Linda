package com.minicoze.server.plugin.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.BizException;
import com.minicoze.server.dto.CreatePluginRequestDTO;
import com.minicoze.server.dto.CreatePluginToolRequestDTO;
import com.minicoze.server.dto.TestToolRequestDTO;
import com.minicoze.server.plugin.entity.PluginEntity;
import com.minicoze.server.plugin.entity.PluginInvocationEntity;
import com.minicoze.server.plugin.entity.PluginToolEntity;
import com.minicoze.server.plugin.mapper.PluginInvocationMapper;
import com.minicoze.server.plugin.mapper.PluginMapper;
import com.minicoze.server.plugin.mapper.PluginToolMapper;
import com.minicoze.server.plugin.service.PluginService;
import com.minicoze.server.vo.PluginDetailVO;
import com.minicoze.server.vo.PluginToolVO;
import com.minicoze.server.vo.PluginVO;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class PluginServiceImpl implements PluginService {

    private final PluginMapper pluginMapper;
    private final PluginToolMapper toolMapper;
    private final PluginInvocationMapper invocationMapper;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;

    public PluginServiceImpl(PluginMapper pluginMapper, PluginToolMapper toolMapper,
                             PluginInvocationMapper invocationMapper, ObjectMapper objectMapper) {
        this.pluginMapper = pluginMapper;
        this.toolMapper = toolMapper;
        this.invocationMapper = invocationMapper;
        this.objectMapper = objectMapper;
        this.restTemplate = new RestTemplate();
    }

    @Override
    public PluginDetailVO createPlugin(CreatePluginRequestDTO request) {
        Long count = pluginMapper.selectCount(new LambdaQueryWrapper<PluginEntity>().eq(PluginEntity::getCode, request.getCode()));
        if (count > 0) throw new BizException(40901, "插件 code 已存在");

        PluginEntity entity = new PluginEntity();
        entity.setName(request.getName());
        entity.setCode(request.getCode());
        entity.setDescription(request.getDescription());
        entity.setIcon(request.getIcon());
        entity.setType("builtin");
        entity.setStatus("active");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        pluginMapper.insert(entity);
        return toDetailVO(entity, List.of());
    }

    @Override
    public List<PluginVO> listPlugins(String keyword) {
        LambdaQueryWrapper<PluginEntity> wrapper = new LambdaQueryWrapper<PluginEntity>().isNull(PluginEntity::getDeletedAt).orderByDesc(PluginEntity::getCreatedAt);
        if (keyword != null && !keyword.trim().isEmpty()) wrapper.like(PluginEntity::getName, keyword.trim());
        return pluginMapper.selectList(wrapper).stream().map(this::toVO).collect(Collectors.toList());
    }

    @Override
    public PluginDetailVO getPluginDetail(String pluginId) {
        PluginEntity entity = getPluginOrThrow(pluginId);
        List<PluginToolEntity> tools = toolMapper.selectList(new LambdaQueryWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getPluginId, entity.getId()).isNull(PluginToolEntity::getDeletedAt));
        return toDetailVO(entity, tools);
    }

    @Override
    public PluginDetailVO addTool(String pluginId, CreatePluginToolRequestDTO request) {
        PluginEntity plugin = getPluginOrThrow(pluginId);
        Long count = toolMapper.selectCount(new LambdaQueryWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getPluginId, plugin.getId()).eq(PluginToolEntity::getCode, request.getCode()));
        if (count > 0) throw new BizException(40901, "该插件下工具 code 已存在");

        PluginToolEntity tool = new PluginToolEntity();
        tool.setPluginId(plugin.getId());
        tool.setName(request.getName());
        tool.setCode(request.getCode());
        tool.setDescription(request.getDescription());
        tool.setParameters(request.getParameters().toString());
        tool.setOutputSchema(request.getOutputSchema() != null ? request.getOutputSchema().toString() : null);
        tool.setStatus("active");
        tool.setCreatedAt(LocalDateTime.now());
        tool.setUpdatedAt(LocalDateTime.now());
        toolMapper.insert(tool);
        return getPluginDetail(pluginId);
    }

    @Override
    public Map<String, Object> testTool(String pluginId, String toolId, TestToolRequestDTO request) {
        Map<String, Object> mockResult = new HashMap<>();
        mockResult.put("toolCallId", "tc_test_" + System.currentTimeMillis());
        mockResult.put("success", true);
        mockResult.put("data", request.getArgs() != null ? objectMapper.convertValue(request.getArgs(), Map.class) : new HashMap<>());
        mockResult.put("error", null);
        mockResult.put("durationMs", 85);
        return mockResult;
    }

    @Override
    public Map<String, Object> invokeTool(String toolName, JsonNode args, String traceId, String toolCallId, String agentId) {
        PluginToolEntity tool = toolMapper.selectOne(new LambdaQueryWrapper<PluginToolEntity>().eq(PluginToolEntity::getCode, toolName));
        if (tool == null) throw new BizException(40400, "工具不存在");

        long startTime = System.currentTimeMillis();

        PluginInvocationEntity invocation = new PluginInvocationEntity();
        invocation.setPluginId(tool.getPluginId());
        invocation.setAgentId(Long.valueOf(agentId));
        invocation.setTraceId(traceId);
        invocation.setToolCallId(toolCallId);
        invocation.setToolCode(toolName);
        invocation.setStatus("running");
        invocation.setArgsSummary(args != null ? args.toString() : null);
        invocation.setStartedAt(LocalDateTime.now());
        invocationMapper.insert(invocation);

        Map<String, Object> resultMap = new HashMap<>();
        try {
            // 注意这里加了 /ai 前缀
            String pythonUrl = "http://localhost:8000/ai/tools/" + toolName + "/invoke";

            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("args", objectMapper.convertValue(args, Map.class));

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

            // 这里加上了泛型防止警告
            Map<String, Object> response = restTemplate.postForObject(pythonUrl, entity, Map.class);

            long duration = System.currentTimeMillis() - startTime;
            invocation.setStatus("success");
            invocation.setDurationMs((int) duration);
            invocation.setOutputSummary(objectMapper.writeValueAsString(response));
            invocation.setFinishedAt(LocalDateTime.now());
            invocationMapper.updateById(invocation);

            return response;

        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            invocation.setStatus("failed");
            invocation.setDurationMs((int) duration);
            invocation.setErrorSummary(e.getMessage());
            invocation.setFinishedAt(LocalDateTime.now());
            invocationMapper.updateById(invocation);

            resultMap.put("success", false);
            resultMap.put("error", "Java调Python失败: " + e.getMessage());
            return resultMap;
        }
    }

    private PluginEntity getPluginOrThrow(String idStr) {
        Long id = Long.valueOf(idStr);
        PluginEntity entity = pluginMapper.selectById(id);
        if (entity == null || entity.getDeletedAt() != null) throw new BizException(40400, "插件不存在");
        return entity;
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
                entity.getCreatedAt() // 注意：如果是 Record 这里必须有 8 个参数
        );
    }

    private PluginDetailVO toDetailVO(PluginEntity entity, List<PluginToolEntity> tools) {
        List<PluginToolVO> toolVOs = tools.stream().map(t -> new PluginToolVO(
                String.valueOf(t.getId()),
                String.valueOf(t.getPluginId()),
                t.getName(),
                t.getCode(),
                t.getDescription(),
                objectMapper.valueToTree(t.getParameters()),
                objectMapper.valueToTree(t.getOutputSchema()),
                t.getStatus()
        )).collect(Collectors.toList());

        // 注意：这里必须对应 PluginDetailVO 的 Record 结构，9 个参数
        return new PluginDetailVO(
                String.valueOf(entity.getId()),
                entity.getName(),
                entity.getCode(),
                entity.getDescription(),
                entity.getIcon(),
                entity.getType(),
                entity.getStatus(),
                entity.getCreatedAt(), // LocalDateTime 类型
                toolVOs                // List 类型
        );
    }
}