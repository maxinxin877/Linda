package com.minicoze.server.common.constant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * jsonb 出参归一化。
 *
 * 为什么需要：jsonb 列的写入方如果先 {@code writeValueAsString} 再塞进 jsonb，
 * 落库的就是 JSON 字符串而不是对象，读出来是 {@code "{\"a\":1}"} 而不是 {@code {"a":1}}。
 * 目前 workflow_run_node 的 input / output 就是这个形态（workflow_run 与
 * plugin_invocation 是正常的对象）。
 *
 * 处理方式：展示层统一解开一层，让前端只面对「对象/数组」一种形态。
 * 这是展示侧的兼容，不代替写入侧修复——写入侧该存对象就该存对象，
 * 否则任何按 jsonb 做查询（-&gt;&gt;、jsonb_path_query）的地方都会踩空。
 */
public final class JsonNodeUtils {

    private JsonNodeUtils() {
    }

    /**
     * 若节点是被二次编码的 JSON 字符串，解析成对象返回；否则原样返回。
     * 解析失败时原样返回，不抛异常——展示层不该因为一条历史脏数据整页打挂。
     */
    public static JsonNode unwrapTextual(JsonNode node, ObjectMapper objectMapper) {
        if (node == null || !node.isTextual()) {
            return node;
        }
        String raw = node.asText();
        if (raw.isBlank()) {
            return node;
        }
        try {
            JsonNode parsed = objectMapper.readTree(raw);
            return parsed == null ? node : parsed;
        } catch (Exception ignored) {
            return node;
        }
    }
}