package com.minicoze.server.plugin.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.plugin.dto.CreatePluginRequestDTO;
import com.minicoze.server.plugin.dto.CreatePluginToolRequestDTO;
import com.minicoze.server.plugin.dto.TestToolRequestDTO;
import com.minicoze.server.plugin.entity.PluginEntity;
import com.minicoze.server.plugin.entity.PluginInvocationEntity;
import com.minicoze.server.plugin.entity.PluginToolEntity;
import com.minicoze.server.plugin.mapper.PluginInvocationMapper;
import com.minicoze.server.plugin.mapper.PluginMapper;
import com.minicoze.server.plugin.mapper.PluginToolMapper;
import com.minicoze.server.plugin.service.PluginService;
import com.minicoze.server.plugin.vo.PluginDetailVO;
import com.minicoze.server.plugin.vo.PluginToolVO;
import com.minicoze.server.plugin.vo.PluginVO;
import com.minicoze.server.plugin.vo.ToolInvokeVO;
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
        if (count > 0) throw new BusinessException(40901, "插件 code 已存在");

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
        if (count > 0) throw new BusinessException(40901, "该插件下工具 code 已存在");

        PluginToolEntity tool = new PluginToolEntity();
        tool.setPluginId(plugin.getId());
        tool.setName(request.getName());
        tool.setCode(request.getCode());
        tool.setDescription(request.getDescription());
        tool.setParameters(request.getParameters());
        tool.setOutputSchema(request.getOutputSchema() != null ? request.getOutputSchema() : null);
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
        Map<String, Object> data = new HashMap<>();
        if (request.getArgs() != null && request.getArgs().has("city")) {
            data.put("city", request.getArgs().get("city").asText());
            data.put("temp", 22);
            data.put("condition", "晴天");
        } else {
            data.put("result", "模拟执行成功");
        }
        mockResult.put("data", data);
        mockResult.put("error", null);
        mockResult.put("durationMs", 85);
        return mockResult;
    }

    @Override
    public ToolInvokeVO invokeTool(String pluginId, String toolCode, JsonNode args, String traceId, String toolCallId, String agentId) {
        // 🌟 联合查询，绝对安全
        PluginToolEntity tool = toolMapper.selectOne(new LambdaQueryWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getPluginId, Long.valueOf(pluginId))
                .eq(PluginToolEntity::getCode, toolCode)
                .isNull(PluginToolEntity::getDeletedAt)
        );

        if (tool == null) throw new BusinessException(40400, "该插件下工具不存在");

        long startTime = System.currentTimeMillis();
        PluginInvocationEntity invocation = new PluginInvocationEntity();
        invocation.setPluginId(tool.getPluginId());
        invocation.setAgentId(Long.valueOf(agentId));
        invocation.setTraceId(traceId);
        invocation.setToolCallId(toolCallId);
        invocation.setToolCode(toolCode);
        invocation.setStatus("running");
        invocation.setArgsSummary(args);
        invocation.setStartedAt(LocalDateTime.now());
        invocationMapper.insert(invocation);

        try {
            String pythonUrl = "http://localhost:8000/ai/tools/" + toolCode + "/invoke";
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("args", objectMapper.convertValue(args, Map.class));
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-Trace-Id", traceId);
            headers.set("X-Service-Token", System.getenv("AGENT_INTERNAL_TOKEN"));
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.postForObject(pythonUrl, entity, Map.class);

            long duration = System.currentTimeMillis() - startTime;
            invocation.setStatus("success");
            invocation.setDurationMs((int) duration);
            if (response != null) invocation.setOutputSummary(objectMapper.valueToTree(response));
            invocation.setFinishedAt(LocalDateTime.now());
            invocationMapper.updateById(invocation);

            if (response != null) {
                ToolInvokeVO vo = objectMapper.convertValue(response, ToolInvokeVO.class);
                return new ToolInvokeVO(toolCallId, vo.success(), vo.data(), vo.error(), (int) duration);
            }
            return new ToolInvokeVO(toolCallId, false, null, "Python 返回为空", 0);
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            invocation.setStatus("failed");
            invocation.setDurationMs((int) duration);
            invocation.setErrorSummary(e.getMessage());
            invocation.setFinishedAt(LocalDateTime.now());
            invocationMapper.updateById(invocation);
            return new ToolInvokeVO(toolCallId, false, null, "Java调Python失败: " + e.getMessage(), (int) duration);
        }
    }

    // 核心实现：不管画布传什么 toolCode，直接反查出它真实的 pluginId
    @Override
    public Long getPluginIdByToolCode(String toolCode) {
        PluginToolEntity tool = toolMapper.selectOne(new LambdaQueryWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getCode, toolCode)
                .isNull(PluginToolEntity::getDeletedAt)
                .last("LIMIT 1"));
        if (tool == null) throw new BusinessException(40400, "未知工具: " + toolCode);
        return tool.getPluginId();
    }

    private PluginEntity getPluginOrThrow(String idStr) {
        Long id = Long.valueOf(idStr);
        PluginEntity entity = pluginMapper.selectById(id);
        if (entity == null || entity.getDeletedAt() != null) throw new BusinessException(40400, "插件不存在");
        return entity;
    }

    private PluginVO toVO(PluginEntity entity) {
        return new PluginVO(entity.getId(), entity.getName(), entity.getCode(), entity.getDescription(), entity.getIcon(), entity.getType(), entity.getStatus(), entity.getCreatedAt());
    }

    private PluginDetailVO toDetailVO(PluginEntity entity, List<PluginToolEntity> tools) {
        List<PluginToolVO> toolVOs = tools.stream().map(t ->
                new PluginToolVO(
                        t.getId(),
                        t.getPluginId(),
                        t.getName(),
                        t.getCode(),
                        t.getDescription(),
                        t.getParameters(),
                        t.getOutputSchema(),
                        t.getStatus()
                )
        ).collect(Collectors.toList());

        return new PluginDetailVO(
                entity.getId(),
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