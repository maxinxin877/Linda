package com.minicoze.server.workflow.service.engine.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.service.engine.NodeExecutor;
import org.springframework.stereotype.Component;

/**
 * 变量赋值节点：把若干「名字 = 值」写进输出，供下游 {@code {{nodeId.name}}} 引用。
 *
 * <p>为什么需要它：一期的数据流是「上一个节点的输出整体当输入」，想拼一句
 * 「用户问题 + 检索结果 + 规则约束」再交给模型就没有地方放。用户在 LLM 节点的
 * 提示词里手写 {@code {{a.x}} {{b.y}}} 能work，但一旦要复用（多个下游都要这组值）
 * 就得每个节点重复写一遍，改一次漏三处。赋值节点把「组合」变成图谱里显式的
 * 一步，下游只引它的字段。
 *
 * <p>为什么值统一按字符串落：与引擎其余部分保持同一口径（
 * {@code VariableResolver} 只做文本替换，没有类型系统）。保留类型需要整条链路
 * 支持结构化的值与 JSONPath，那是另一个量级的设计，v2 不做。数字/布尔要当数字
 * 用时由下游节点自己转换，不能指望引擎替它猜。
 *
 * <p>为什么节点的 data 里必须已经解析过变量：引擎在执行前会对 {@code node.data}
 * 整体跑一遍 {@code VariableResolver}，所以这里拿到的 value 已经是替换后的文本。
 * 反过来，如果这里再解析一次，会把用户字面量里本来就有的 {@code {{}}} 二次替换，
 * 属于典型的多层解析 bug。
 */
@Component
public class AssignNodeExecutor implements NodeExecutor {

    private final ObjectMapper objectMapper;

    public AssignNodeExecutor(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
        JsonNode data = node.getData();
        JsonNode assignments = (data == null) ? null : data.get("assignments");
        if (assignments == null || !assignments.isArray() || assignments.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "变量赋值节点未配置 assignments（形如 [{\"name\":\"text\",\"value\":\"...\"}]）");
        }

        ObjectNode output = objectMapper.createObjectNode();
        for (JsonNode item : assignments) {
            if (item == null || !item.isObject()) {
                continue;
            }
            JsonNode nameNode = item.get("name");
            String name = (nameNode == null || nameNode.isNull()) ? null : nameNode.asText();
            if (name == null || name.isBlank()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "变量赋值节点存在未命名的赋值项");
            }
            JsonNode valueNode = item.get("value");
            String value = (valueNode == null || valueNode.isNull()) ? "" : valueNode.asText();
            // 同名多次赋值以最后一次为准，与「从上往下逐条执行」的直觉一致，
            // 也避免因为 undefined 字段让下游拿到旧值。
            output.put(name.trim(), value);
        }

        if (output.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "变量赋值节点没有产生任何可用变量");
        }
        return output.toString();
    }

    @Override
    public String getType() {
        return "assign";
    }
}
