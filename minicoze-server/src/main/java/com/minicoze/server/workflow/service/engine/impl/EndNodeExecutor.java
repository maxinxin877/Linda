package com.minicoze.server.workflow.service.engine.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.service.engine.NodeExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 结束节点：按 {@code data.outputs} 组装最终返回值。
 *
 * <p>一期的 EndNodeExecutor 只做 {@code return inputData}，面板里配的
 * 「输出参数」完全不生效：用户把 {@code result = {{node_2.output}}} 配好，跑完拿到的
 * 仍是最后一个节点的原始输出 —— 这比"没有这个功能"更伤，因为界面看起来是配好的。
 *
 * <p><b>空 value 一律跳过</b>：新建结束节点时默认是 {@code outputs:[{name:"result", value:""}]}，
 * 若把空串当成"要返回空字符串"，就会把真实输出吞掉。因此只处理有值的条目；
 * 一条有效的都没有（没配 / 全空）时<b>退回透传</b>，保证老画布与默认节点行为不变。
 */
@Component
public class EndNodeExecutor implements NodeExecutor {

    private static final Logger log = LoggerFactory.getLogger(EndNodeExecutor.class);

    private final ObjectMapper objectMapper;

    public EndNodeExecutor(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
        JsonNode data = node.getData();
        JsonNode outputs = (data == null) ? null : data.get("outputs");

        if (outputs == null || !outputs.isArray() || outputs.isEmpty()) {
            return inputData;
        }

        ObjectNode result = objectMapper.createObjectNode();
        int used = 0;

        for (JsonNode item : outputs) {
            String name = text(item, "name");
            if (name == null) {
                // 没有名字的条目无法映射，跳过而不是让整次运行失败
                continue;
            }
            JsonNode valueNode = item.get("value");
            if (valueNode == null || valueNode.isNull()) {
                continue;
            }
            String value = valueNode.asText();
            if (value == null || value.isBlank()) {
                // 空 value = 没配（新建节点的默认状态），跳过，避免把输出吞成空串
                continue;
            }
            result.put(name, value);
            used++;
        }

        if (used == 0) {
            // 一条有效的都没有：退回透传，保持与一期一致
            return inputData;
        }

        try {
            return objectMapper.writeValueAsString(result);
        } catch (Exception e) {
            // 序列化失败不该让整次运行挂掉：记日志并按透传处理
            log.warn("结束节点输出序列化失败，退回透传 traceId={}", traceId, e);
            return inputData;
        }
    }

    private static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText();
        return (text == null || text.isBlank()) ? null : text.trim();
    }

    @Override
    public String getType() {
        return "end";
    }
}
