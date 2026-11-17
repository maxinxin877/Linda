package com.minicoze.server.openapi.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 创建/更新 Key 的请求体反序列化测试。
 *
 * <p>重点是 agentId 的精度：雪花 ID 是 19 位（如 2119381890632253441），
 * 超过 JavaScript 的安全整数上限 2^53。调用方用 JSON 数字传会丢精度，
 * 用 JSON 字符串传则必须能被精确解析成 Long。
 */
class ApiKeyRequestDTOTest {

    private static final long BIG_AGENT_ID = 2119381890632253441L;

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void agentIdAsStringKeepsFullPrecision() throws Exception {
        String json = "{\"name\":\"x\",\"agentId\":\"2119381890632253441\"}";

        CreateApiKeyRequestDTO dto =
                mapper.readValue(json, CreateApiKeyRequestDTO.class);

        assertEquals(BIG_AGENT_ID, dto.agentId(),
                "字符串形式的雪花 ID 必须精确解析，不能末位丢失");
    }

    @Test
    void agentIdAsJsonNumberKeepsFullPrecision() throws Exception {
        // JSON 数字字面量也必须精确：Jackson 走 BigInteger 解析，不经过 double
        String json = "{\"name\":\"x\",\"agentId\":2119381890632253441}";

        CreateApiKeyRequestDTO dto =
                mapper.readValue(json, CreateApiKeyRequestDTO.class);

        assertEquals(BIG_AGENT_ID, dto.agentId(),
                "JSON 数字形式的雪花 ID 同样不能丢精度");
    }

    @Test
    void updateAgentIdAsStringKeepsFullPrecision() throws Exception {
        String json = "{\"agentId\":\"2119381890632253441\"}";

        UpdateApiKeyRequestDTO dto =
                mapper.readValue(json, UpdateApiKeyRequestDTO.class);

        assertEquals(BIG_AGENT_ID, dto.agentId());
    }
}

