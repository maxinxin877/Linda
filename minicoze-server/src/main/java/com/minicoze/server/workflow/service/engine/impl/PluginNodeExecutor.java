package com.minicoze.server.workflow.service.engine.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.plugin.service.PluginService;
import com.minicoze.server.plugin.vo.ToolInvokeVO;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.service.engine.NodeExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
public class PluginNodeExecutor implements NodeExecutor {

    private static final Logger log = LoggerFactory.getLogger(PluginNodeExecutor.class);

    private final ObjectMapper objectMapper;
    private final PluginService pluginService;

    public PluginNodeExecutor(ObjectMapper objectMapper, PluginService pluginService) {
        this.objectMapper = objectMapper;
        this.pluginService = pluginService;
    }

    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
        try {
            JsonNode data = node.getData();
            if (data == null) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "插件节点缺失 data 配置");
            }

            String toolCode = "";
            if (data.has("toolName")) {
                toolCode = data.get("toolName").asText();
            } else if (data.has("toolCode")) {
                toolCode = data.get("toolCode").asText();
            }

            if (toolCode == null || toolCode.isEmpty()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "插件节点缺失 toolName 配置");
            }

            JsonNode argsNode = data.get("inputs");
            Map<String, Object> argsMap = new HashMap<>();
            if (argsNode != null && argsNode.isArray()) {
                for (JsonNode item : argsNode) {
                    if (item.has("name") && item.has("value")) {
                        argsMap.put(
                                item.get("name").asText(),
                                objectMapper.convertValue(item.get("value"), Object.class)
                        );
                    }
                }
            }
            JsonNode argsJson = objectMapper.valueToTree(argsMap);

            // agentId 只用于插件调用流水的归因，不参与权限判断。
            // 一期硬编码 "1001"：编辑器里跑一次工作流，流水就挂到一个不存在的 Agent 上，
            // 统计与排障时完全对不上账。这里改成「运行上下文 > 上游输出 > null」——
            // 没有 Agent 就老实记 null，记错比不记更难排查。
            String effectiveAgentId = resolveAgentId(agentId, inputData);

            String toolCallId = "call_" + System.currentTimeMillis();
            // 画布里配的是完整工具名 pluginCode__toolCode（模型调用时也是这个形态），
            // 但 plugin_tool.code 自 V1.5.8 起只存裸名。直接拿完整名去反查
            // 会得到「未知工具: weather_02__get_weather」，所以先拆前缀。
            String resolvedPluginId = null;
            String resolvedToolCode = toolCode;
            int sep = toolCode.indexOf("__");
            if (sep > 0 && sep < toolCode.length() - 2) {
                String pluginCode = toolCode.substring(0, sep);
                resolvedToolCode = toolCode.substring(sep + 2);
                resolvedPluginId = String.valueOf(pluginService.getPluginIdByCode(pluginCode));
            }
            Long realPluginId = (resolvedPluginId == null || resolvedPluginId.isBlank())
                    ? pluginService.getPluginIdByToolCode(resolvedToolCode)
                    : Long.valueOf(resolvedPluginId);

            log.info("插件节点正在通过进程内调用执行工具，ToolName: {}, Args: {}, agentId: {}, TraceId: {}",
                    toolCode, argsMap, effectiveAgentId, traceId);

            ToolInvokeVO response = pluginService.invokeTool(
                    String.valueOf(realPluginId),
                    resolvedToolCode,
                    argsJson,
                    traceId,
                    toolCallId,
                    effectiveAgentId,
                    // 来源标成 workflow：同一张流水表也收 Agent 对话与评测的调用，
                    // 不区分就分不清「工作流把工具调挂了」还是「对话里调挂了」
                    "workflow"
            );

            // 插件执行失败（含超时）必须让节点失败，否则 run_node 会记成 success
            if (response == null || !Boolean.TRUE.equals(response.success())) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR,
                        "插件执行失败: " + (response == null ? "返回为空" : response.error()));
            }

            Map<String, String> output = new HashMap<>();
            output.put("output", objectMapper.writeValueAsString(response));
            return objectMapper.writeValueAsString(output);

        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("插件节点执行失败, traceId: {}", traceId, e);
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "插件节点执行失败: " + e.getMessage());
        }
    }

    /**
     * agentId 取值顺序：运行上下文 > 上游输出。
     * 不做格式校验：插件调用只把它当归因标签，非法值由 PluginService 自己抛参数错误。
     */
    private String resolveAgentId(String agentId, String inputData) {
        if (agentId != null && !agentId.isBlank()) {
            return agentId;
        }
        try {
            JsonNode input = objectMapper.readTree(inputData);
            if (input != null && input.hasNonNull("agentId")) {
                String fromInput = input.get("agentId").asText();
                return (fromInput == null || fromInput.isBlank()) ? null : fromInput;
            }
        } catch (Exception ignored) {
            // 上游是纯文本时解析必然失败，按「无 Agent」处理
        }
        return null;
    }

    @Override
    public String getType() {
        return "plugin";
    }
}
