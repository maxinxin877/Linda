package com.minicoze.server.plugin.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.minicoze.server.common.ErrorCode;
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
import org.springframework.util.CollectionUtils;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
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

    // ==================== 插件管理 ====================

    @Override
    public PluginDetailVO createPlugin(CreatePluginRequestDTO request) {
        Long count = pluginMapper.selectCount(new LambdaQueryWrapper<PluginEntity>()
                .eq(PluginEntity::getCode, request.getCode()));
        if (count > 0) throw new BusinessException(ErrorCode.DUPLICATE_SUBMIT, "插件 code 已存在");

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
        LambdaQueryWrapper<PluginEntity> wrapper = new LambdaQueryWrapper<PluginEntity>()
                .isNull(PluginEntity::getDeletedAt)
                .orderByDesc(PluginEntity::getCreatedAt);
        if (keyword != null && !keyword.trim().isEmpty()) {
            wrapper.like(PluginEntity::getName, keyword.trim());
        }
        return pluginMapper.selectList(wrapper).stream().map(this::toVO).collect(Collectors.toList());
    }

    @Override
    public PluginDetailVO getPluginDetail(String pluginId) {
        PluginEntity entity = getPluginOrThrow(pluginId);
        List<PluginToolEntity> tools = toolMapper.selectList(new LambdaQueryWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getPluginId, entity.getId())
                .isNull(PluginToolEntity::getDeletedAt));
        return toDetailVO(entity, tools);
    }

    @Override
    public PluginDetailVO addTool(String pluginId, CreatePluginToolRequestDTO request) {
        PluginEntity plugin = getPluginOrThrow(pluginId);
        Long count = toolMapper.selectCount(new LambdaQueryWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getPluginId, plugin.getId())
                .eq(PluginToolEntity::getCode, request.getCode()));
        if (count > 0) throw new BusinessException(ErrorCode.DUPLICATE_SUBMIT, "该插件下工具 code 已存在");

        PluginToolEntity tool = new PluginToolEntity();
        tool.setPluginId(plugin.getId());
        tool.setName(request.getName());
        tool.setCode(request.getCode());
        tool.setDescription(request.getDescription());
        tool.setParameters(request.getParameters());
        tool.setOutputSchema(request.getOutputSchema());
        tool.setStatus("active");
        tool.setCreatedAt(LocalDateTime.now());
        tool.setUpdatedAt(LocalDateTime.now());
        toolMapper.insert(tool);
        return getPluginDetail(pluginId);
    }

    @Override
    public Map<String, Object> testTool(String pluginId, String toolId, TestToolRequestDTO request) {
        PluginToolEntity tool = requireTool(pluginId, toolId);
        validateArgs(tool, request.getArgs());

        Map<String, Object> mockResult = new HashMap<>();
        mockResult.put("toolCallId", "tc_test_" + System.currentTimeMillis());
        mockResult.put("success", true);

        Map<String, Object> data = new HashMap<>();
        JsonNode args = request.getArgs();
        if (args != null && args.has("city")) {
            data.put("city", args.get("city").asText());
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

    // ==================== 正式执行（写流水） ====================
    @Override
    public ToolInvokeVO invokeTool(String pluginId, String toolCode, JsonNode args,
                                   String traceId, String toolCallId, String agentId) {
        PluginToolEntity tool = toolMapper.selectOne(new LambdaQueryWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getPluginId, Long.valueOf(pluginId))
                .eq(PluginToolEntity::getCode, toolCode)
                .isNull(PluginToolEntity::getDeletedAt));
        if (tool == null) throw new BusinessException(ErrorCode.NOT_FOUND, "该插件下工具不存在");

        Long agentIdVal = null;
        if (agentId != null && !agentId.isBlank()) {
            try {
                agentIdVal = Long.valueOf(agentId);
            } catch (NumberFormatException e) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "agentId 格式非法: " + agentId);
            }
        }

        long startTime = System.currentTimeMillis();
        PluginInvocationEntity invocation = new PluginInvocationEntity();
        invocation.setPluginId(tool.getPluginId());
        invocation.setAgentId(agentIdVal);
        invocation.setTraceId(traceId);
        invocation.setToolCallId(toolCallId);
        invocation.setToolCode(toolCode);
        invocation.setStatus("running");
        invocation.setArgsSummary(args);
        invocation.setStartedAt(LocalDateTime.now());
        invocationMapper.insert(invocation);

        try {
            validateArgs(tool, args);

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
        } catch (BusinessException e) {
            long duration = System.currentTimeMillis() - startTime;
            invocation.setStatus("failed");
            invocation.setDurationMs((int) duration);
            invocation.setErrorSummary(e.getMessage());
            invocation.setFinishedAt(LocalDateTime.now());
            invocationMapper.updateById(invocation);
            throw e;
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            invocation.setStatus("failed");
            invocation.setDurationMs((int) duration);
            invocation.setErrorSummary(e.getMessage());
            invocation.setFinishedAt(LocalDateTime.now());
            invocationMapper.updateById(invocation);
            return new ToolInvokeVO(toolCallId, false, null, "Java调Python失败: " + e.getMessage(), 0);
        }
    }

    // ==================== 工具 code 解析 ====================
    @Override
    public Long getPluginIdByCode(String pluginCode) {
        if (pluginCode == null || pluginCode.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "plugin_code 不能为空");
        }
        PluginEntity plugin = pluginMapper.selectOne(new LambdaQueryWrapper<PluginEntity>()
                .eq(PluginEntity::getCode, pluginCode)
                .isNull(PluginEntity::getDeletedAt)
                .last("LIMIT 1"));
        if (plugin == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "插件不存在: " + pluginCode);
        }
        return plugin.getId();
    }

    @Override
    public String getToolCodeByPluginAndCode(Long pluginId, String toolCode, String fullToolCode) {
        if (pluginId == null) throw new BusinessException(ErrorCode.PARAM_INVALID, "pluginId 不能为空");
        if (toolCode == null || toolCode.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "tool_code 不能为空");
        }

        PluginToolEntity tool = toolMapper.selectOne(new LambdaQueryWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getPluginId, pluginId)
                .eq(PluginToolEntity::getCode, fullToolCode)
                .isNull(PluginToolEntity::getDeletedAt)
                .last("LIMIT 1"));

        if (tool == null && !toolCode.contains("__")) {
            tool = toolMapper.selectOne(new LambdaQueryWrapper<PluginToolEntity>()
                    .eq(PluginToolEntity::getPluginId, pluginId)
                    .isNull(PluginToolEntity::getDeletedAt)
                    .and(w -> w.eq(PluginToolEntity::getCode, toolCode)
                            .or()
                            .likeRight(PluginToolEntity::getCode, toolCode + "__"))
                    .last("LIMIT 1"));
        }

        if (tool == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "该插件下工具不存在: " + toolCode);
        }
        return tool.getCode();
    }

    @Override
    public Long getPluginIdByToolCode(String toolCode) {
        PluginToolEntity tool = toolMapper.selectOne(new LambdaQueryWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getCode, toolCode)
                .isNull(PluginToolEntity::getDeletedAt)
                .last("LIMIT 1"));
        if (tool == null) throw new BusinessException(ErrorCode.NOT_FOUND, "未知工具: " + toolCode);
        return tool.getPluginId();
    }

    // ==================== 【核心E Agent调度内部调用】 ====================
    @Override
    public List<Map<String, Object>> getToolsByPluginIds(List<Long> pluginIds) {
        if (CollectionUtils.isEmpty(pluginIds)) {
            return new ArrayList<>();
        }

        LambdaQueryWrapper<PluginToolEntity> wrapper = new LambdaQueryWrapper<PluginToolEntity>();
        wrapper.in(PluginToolEntity::getPluginId, pluginIds)
                .eq(PluginToolEntity::getStatus, "active")
                .isNull(PluginToolEntity::getDeletedAt);

        List<PluginToolEntity> toolList = toolMapper.selectList(wrapper);
        if (CollectionUtils.isEmpty(toolList)) {
            return new ArrayList<>();
        }

        List<Long> realPluginIdList = toolList.stream()
                .map(PluginToolEntity::getPluginId)
                .distinct()
                .collect(Collectors.toList());

        Map<Long, PluginEntity> pluginMap = pluginMapper.selectBatchIds(realPluginIdList)
                .stream()
                .filter(p -> "active".equals(p.getStatus()) && p.getDeletedAt() == null)
                .collect(Collectors.toMap(PluginEntity::getId, p -> p));

        List<Map<String, Object>> result = new ArrayList<>();
        for (PluginToolEntity tool : toolList) {
            PluginEntity plugin = pluginMap.get(tool.getPluginId());
            if (plugin == null) {
                continue;
            }

            Map<String, Object> map = new HashMap<>();
            map.put("pluginId", plugin.getId());
            map.put("pluginCode", plugin.getCode());
            map.put("pluginName", plugin.getName());
            map.put("toolId", tool.getId());
            map.put("toolCode", tool.getCode());
            map.put("toolName", tool.getName());

            // 防大模型空指针崩溃
            map.put("description", tool.getDescription() != null ? tool.getDescription() : "");
            map.put("parameters", toParametersMap(tool.getParameters()));
            result.add(map);
        }
        return result;
    }


    @Override
    public List<Map<String, Object>> getAllActiveTools() {
        // 查全量，不需要传 ID
        LambdaQueryWrapper<PluginToolEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(PluginToolEntity::getStatus, "active")
                .isNull(PluginToolEntity::getDeletedAt);

        List<PluginToolEntity> toolList = toolMapper.selectList(wrapper);
        if (CollectionUtils.isEmpty(toolList)) {
            return new ArrayList<>();
        }

        List<Long> realPluginIdList = toolList.stream()
                .map(PluginToolEntity::getPluginId)
                .distinct()
                .collect(Collectors.toList());

        Map<Long, PluginEntity> pluginMap = pluginMapper.selectBatchIds(realPluginIdList)
                .stream()
                .filter(p -> "active".equals(p.getStatus()) && p.getDeletedAt() == null)
                .collect(Collectors.toMap(PluginEntity::getId, p -> p));

        List<Map<String, Object>> result = new ArrayList<>();
        for (PluginToolEntity tool : toolList) {
            PluginEntity plugin = pluginMap.get(tool.getPluginId());
            if (plugin == null) continue;

            Map<String, Object> map = new HashMap<>();
            map.put("pluginId", String.valueOf(plugin.getId()));
            map.put("pluginCode", plugin.getCode());
            map.put("pluginName", plugin.getName());
            map.put("toolId", String.valueOf(tool.getId()));
            map.put("toolCode", tool.getCode());
            map.put("toolName", tool.getName());
            map.put("description", tool.getDescription() != null ? tool.getDescription() : "");
            map.put("parameters", toParametersMap(tool.getParameters()));
            result.add(map);
        }
        return result;
    }

    /**
     * 将 JsonNode 类型的 parameters 转为 Map，确保返回给大模型的类型是纯粹的 Map
     */
    private Object toParametersMap(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode() || node.isEmpty()) {
            return new HashMap<String, Object>(); // 返回空对象，防止大模型解析 null 崩溃
        }
        if (!node.isObject()) {
            return new HashMap<String, Object>(); // 非对象的脏数据也按空对象兜底
        }
        // 核心动作：利用 Jackson 把它彻底转成 Map<String, Object>
        return objectMapper.convertValue(node, new TypeReference<Map<String, Object>>() {});
    }

    // ==================== 私有工具方法 ====================

    private PluginToolEntity requireTool(String pluginId, String toolId) {
        if (pluginId == null || pluginId.isBlank()) throw new BusinessException(ErrorCode.PARAM_INVALID, "pluginId 不能为空");
        if (toolId == null || toolId.isBlank()) throw new BusinessException(ErrorCode.PARAM_INVALID, "toolId 不能为空");

        PluginToolEntity tool;
        try {
            tool = toolMapper.selectOne(new LambdaQueryWrapper<PluginToolEntity>()
                    .eq(PluginToolEntity::getPluginId, Long.valueOf(pluginId))
                    .eq(PluginToolEntity::getId, Long.valueOf(toolId))
                    .isNull(PluginToolEntity::getDeletedAt));
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "pluginId 或 toolId 格式非法");
        }
        if (tool == null) throw new BusinessException(ErrorCode.NOT_FOUND, "工具不存在或不属于该插件");
        return tool;
    }

    private void validateArgs(PluginToolEntity tool, JsonNode args) {
        JsonNode parameters = tool.getParameters();
        if (parameters == null || parameters.isNull()) return;

        JsonNode required = parameters.get("required");
        if (required == null || !required.isArray() || required.isEmpty()) return;

        for (JsonNode field : required) {
            String fieldName = field.asText();
            JsonNode value = (args == null) ? null : args.get(fieldName);
            if (value == null || value.isNull() || value.asText().isBlank()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "缺少必填参数: " + fieldName);
            }
        }
    }

    private PluginEntity getPluginOrThrow(String idStr) {
        if (idStr == null || idStr.isBlank()) throw new BusinessException(ErrorCode.PARAM_INVALID, "pluginId 不能为空");
        Long id;
        try {
            id = Long.valueOf(idStr);
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "pluginId 格式非法");
        }
        PluginEntity entity = pluginMapper.selectById(id);
        if (entity == null || entity.getDeletedAt() != null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "插件不存在");
        }
        return entity;
    }

    private PluginVO toVO(PluginEntity entity) {
        return new PluginVO(entity.getId(), entity.getName(), entity.getCode(),
                entity.getDescription(), entity.getIcon(), entity.getType(),
                entity.getStatus(), entity.getCreatedAt());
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