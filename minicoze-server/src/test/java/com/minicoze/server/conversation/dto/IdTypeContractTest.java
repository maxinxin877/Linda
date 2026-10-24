package com.minicoze.server.conversation.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * ID 类型契约测试（2026-10-22）。
 *
 * <p>🔴 <b>团队已对齐：agentId / conversationId / workflowId / messageId 都是 BIGINT</b>，
 * Java 侧字段类型统一为 {@code Long}。
 *
 * <p><b>但浏览器侧的 JSON 形态不能变</b>：出参仍必须是字符串（防 JS 大数精度丢失），
 * 入参仍必须能接住浏览器传来的字符串。本测试固化的正是这条边界：
 *
 * <ul>
 *   <li>出参：{@code Long} → 字符串（JacksonConfig 全局规则）</li>
 *   <li>入参：字符串 → {@code Long}（Jackson 自动转换，前端不用改）</li>
 * </ul>
 *
 * <p>⚠️ <b>不起 Spring 容器</b>：只验 JSON 转换，不需要上下文。
 */
class IdTypeContractTest {

    /** 与应用内 JacksonConfig 保持一致（Long→String） */
    private final ObjectMapper browserMapper = new ObjectMapper()
            .registerModule(new com.fasterxml.jackson.databind.module.SimpleModule()
                    .addSerializer(Long.class,
                            com.fasterxml.jackson.databind.ser.std.ToStringSerializer.instance))
            .registerModule(new com.fasterxml.jackson.databind.module.SimpleModule()
                    .addSerializer(Long.TYPE,
                            com.fasterxml.jackson.databind.ser.std.ToStringSerializer.instance));

    @Test
    @DisplayName("🔴 浏览器传来的字符串 ID 能被自动转成 Long（前端不用改）")
    void stringIdIsAcceptedAsLong() throws Exception {
        String json = "{\"conversationId\":\"1857394857386752000\","
                + "\"agentId\":\"1857394857386752001\",\"content\":\"你好\"}";

        ChatRequestDTO dto = browserMapper.readValue(json, ChatRequestDTO.class);

        assertEquals(1857394857386752000L, dto.conversationId());
        assertEquals(1857394857386752001L, dto.agentId());
    }

    @Test
    @DisplayName("🔴 浏览器传来的数字 ID 也能收（不挑格式）")
    void numericIdIsAcceptedAsLong() throws Exception {
        String json = "{\"conversationId\":1857394857386752000,"
                + "\"agentId\":1857394857386752001,\"content\":\"你好\"}";

        ChatRequestDTO dto = browserMapper.readValue(json, ChatRequestDTO.class);

        assertEquals(1857394857386752000L, dto.conversationId());
        assertEquals(1857394857386752001L, dto.agentId());
    }

    @Test
    @DisplayName("🔴 出参形态不变：Long 序列化成字符串（前端无感）")
    void longIsSerializedAsString() throws Exception {
        ChatRequestDTO dto = new ChatRequestDTO(
                1857394857386752000L, 1857394857386752001L, "你好", null, false);

        String json = browserMapper.writeValueAsString(dto);

        assertEquals(true, json.contains("\"conversationId\":\"1857394857386752000\""),
                "conversationId 应为字符串：" + json);
        assertEquals(true, json.contains("\"agentId\":\"1857394857386752001\""),
                "agentId 应为字符串：" + json);
    }

    @Test
    @DisplayName("🔴 conversationId 不传 = 新会话（null 不能被当成 0）")
    void absentConversationIdStaysNull() throws Exception {
        String json = "{\"agentId\":\"1857394857386752001\",\"content\":\"你好\"}";

        ChatRequestDTO dto = browserMapper.readValue(json, ChatRequestDTO.class);

        assertNull(dto.conversationId(), "不传就该是 null");
    }

    @Test
    @DisplayName("🔴 stop 接口的 conversationId 同样接字符串")
    void stopAcceptsStringId() throws Exception {
        String json = "{\"conversationId\":\"1857394857386752000\",\"traceId\":\"abc\"}";

        StopChatRequestDTO dto = browserMapper.readValue(json, StopChatRequestDTO.class);

        assertEquals(1857394857386752000L, dto.conversationId());
    }
}
