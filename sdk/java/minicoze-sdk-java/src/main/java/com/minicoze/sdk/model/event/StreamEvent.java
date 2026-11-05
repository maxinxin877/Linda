package com.minicoze.sdk.model.event;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 一个 SSE 帧。
 *
 * @param type 帧类型：start / token / tool_call / tool_result / reference / done / error
 * @param data 已解析的 JSON 内容
 * @param raw  原始 data 文本（排查问题用）
 */
public record StreamEvent(String type, JsonNode data, String raw) {

    /** 取字符串字段的快捷方式 */
    public String text(String field) {
        return data == null ? null : data.path(field).asText(null);
    }
}
