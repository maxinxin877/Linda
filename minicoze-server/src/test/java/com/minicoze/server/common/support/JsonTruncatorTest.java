package com.minicoze.server.common.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 截断逻辑的边界测试。
 *
 * 为什么单独测：这一层同时服务工作流节点落库与插件流水落库，一旦截断出错
 * 会导致两种静默故障 —— 要么库被撑爆（没截住），要么真实数据被标记对象替换（截多了）。
 * 所以既要验证「超限被替换」，也要有「未超限原样返回」的对照用例。
 */
class JsonTruncatorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void keepsSmallNodeUntouched() throws Exception {
        JsonNode node = objectMapper.readTree("{\"answer\":\"你好\"}");

        assertSame(node, JsonTruncator.truncate(node, 1024), "未超限必须返回原对象，不能包一层标记");
        assertFalse(JsonTruncator.isTruncated(node));
    }

    @Test
    void replacesOversizedNodeWithMarker() throws Exception {
        String big = "x".repeat(5000);
        JsonNode node = objectMapper.readTree("{\"answer\":\"" + big + "\"}");

        JsonNode truncated = JsonTruncator.truncate(node, 100);

        assertTrue(JsonTruncator.isTruncated(truncated));
        assertEquals(node.toString().length(), truncated.get(JsonTruncator.FIELD_ORIGINAL_CHARS).asInt(),
                "必须记住原始长度，否则排查时无法判断丢了多大");
        assertEquals(100, truncated.get(JsonTruncator.FIELD_PREVIEW).asText().length(),
                "预览长度应等于上限（按字符截断，不做二次压缩）");
        assertFalse(truncated.has("answer"), "原字段名不能保留，否则前端会把它当真实结果解析");
    }

    @Test
    void truncatedMarkerIsStillValidJson() throws Exception {
        JsonNode node = objectMapper.readTree("{\"answer\":\"" + "y".repeat(2000) + "\"}");

        JsonNode truncated = JsonTruncator.truncate(node, 50);
        // 两列都是 jsonb：写进去的必须是可解析 JSON，往返一次不报错才算合格
        String roundTrip = objectMapper.writeValueAsString(truncated);

        assertTrue(roundTrip.startsWith("{"), "输出必须是 JSON 对象而非裸字符串");
        assertTrue(JsonTruncator.isTruncated(objectMapper.readTree(roundTrip)));
    }

    @Test
    void exactLimitIsNotTruncated() throws Exception {
        JsonNode node = objectMapper.readTree("\"abc\"");
        int length = node.toString().length();

        assertSame(node, JsonTruncator.truncate(node, length), "刚好等于上限属于「没超」，不应截断");
    }

    @Test
    void nullPassesThrough() {
        assertNull(JsonTruncator.truncate(null, 100));
        assertSame(JsonNodeFactory.instance.nullNode(), JsonTruncator.truncate(JsonNodeFactory.instance.nullNode(), 100),
                "JSON null 说明本来就没内容，补标记反而会把「无输出」变成「输出被截断」");
        assertFalse(JsonTruncator.isTruncated(JsonNodeFactory.instance.nullNode()));
    }

    @Test
    void nonPositiveLimitDisablesTruncation() throws Exception {
        JsonNode node = objectMapper.readTree("{\"answer\":\"" + "z".repeat(5000) + "\"}");

        assertSame(node, JsonTruncator.truncate(node, 0), "上限为 0 表示调用方显式关闭截断");
        assertSame(node, JsonTruncator.truncate(node, -1));
    }

    @Test
    void defaultLimitIsHundredKb() {
        assertEquals(102400, JsonTruncator.DEFAULT_MAX_CHARS);
    }
}
