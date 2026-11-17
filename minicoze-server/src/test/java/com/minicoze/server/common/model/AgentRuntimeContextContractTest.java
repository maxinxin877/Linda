package com.minicoze.server.common.model;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * AgentConfig 契约测试（2026-10-21）。
 *
 * 🔴 防的是「模型连接信息没送到 Python」：改动前
 * {@code baseUrl} / {@code apiKey} 是 Python 侧的固定配置项，
 * 装配时根本不进请求体。现在改为由 Java 按 Agent 动态装配并下发，
 * 契约字段名必须与 Python 侧 {@code app/agent/schema.py} 逐字一致
 * （{@code baseUrl} / {@code apiKey}），少一个 Python 就读不到。
 *
 * ⚠️ 不起 Spring 容器：本测试只验 JSON 字段名，不需要上下文
 * （起容器会因 {@code AGENT_INTERNAL_TOKEN} 未配置而失败）。
 */
class AgentRuntimeContextContractTest {

    /** 与应用内 JacksonConfig 保持一致（Long→String 的规则会影响输出形态） */
    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new com.fasterxml.jackson.databind.module.SimpleModule()
                    .addSerializer(Long.class,
                            com.fasterxml.jackson.databind.ser.std.ToStringSerializer.instance))
            .registerModule(new com.fasterxml.jackson.databind.module.SimpleModule()
                    .addSerializer(Long.TYPE,
                            com.fasterxml.jackson.databind.ser.std.ToStringSerializer.instance));

    @Test
    @DisplayName("🔴 AgentConfig 序列化后必须含 baseUrl / apiKey（Python 按这两个字段读）")
    void agentConfigCarriesModelConnection() throws Exception {
        AgentRuntimeContext.AgentConfig config = new AgentRuntimeContext.AgentConfig(
                1001L,            // agentId
                7L,               // versionId
                3L,               // modelId
                "qwen-plus",      // modelName
                "https://dashscope.aliyuncs.com/compatible-mode/v1",  // baseUrl
                "sk-xxx",         // apiKey
                "你是助手",        // systemPrompt
                0.7,
                0.9,              // topP
                1024,
                "bailian",        // modelProvider
                Map.of(),
                // protocol 放末尾（record 按位置传参），null 表示按 openai 处理
                null);

        String json = objectMapper.writeValueAsString(config);

        assertTrue(json.contains("\"baseUrl\""), "缺 baseUrl 字段：" + json);
        assertTrue(json.contains("\"apiKey\""), "缺 apiKey 字段：" + json);
        assertTrue(json.contains("qwen-plus"), "缺 modelName：" + json);
        assertTrue(json.contains("dashscope.aliyuncs.com"), "缺 baseUrl 值：" + json);
    }

    @Test
    @DisplayName("🔴 字段名必须与 Python 侧 alias 一致（baseUrl / apiKey，不是 base_url / api_key）")
    void fieldNamesMatchPythonAlias() throws Exception {
        AgentRuntimeContext.AgentConfig config = new AgentRuntimeContext.AgentConfig(
                1L, null, null, "m", "http://x/v1", "k", "", 0.7, null, 1024, null, Map.of(), null);

        String json = objectMapper.writeValueAsString(config);

        assertTrue(json.contains("\"baseUrl\""), "应为 baseUrl：" + json);
        assertTrue(json.contains("\"apiKey\""), "应为 apiKey：" + json);
        // Python 侧 pydantic 用的是 alias=baseUrl / alias=apiKey，
        // 下划线形式会读不到 → 静默拿不到连接信息
        assertFalse(json.contains("base_url"), "不应出现下划线形式 base_url：" + json);
        assertFalse(json.contains("api_key"), "不应出现下划线形式 api_key：" + json);
    }

    @Test
    @DisplayName("agentId 必须序列化成数值且键名是 agentId（Python 按别名读）")
    void agentIdIsSerializedAsNumber() throws Exception {
        AgentRuntimeContext.AgentConfig config = new AgentRuntimeContext.AgentConfig(
                1234567890123456789L, null, null, null, null, null, null, null, null, null, null,
                Map.of(), null);

        String json = objectMapper.writeValueAsString(config);

        // 🔴 断言「值」不是「键」：字段为 null 时序列化同样会输出 "agentId":null，
        //    json.contains("agentId") 这种写法对 null 也成立 → 假绿（曾因此漏掉
        //    agentId 恒 null 导致插件/工作流必失败的 P0）。
        //    本类模拟 JacksonConfig 的 Long→String，故值是带引号的字符串；
        //    真实 Java→Python 链路走 HttpClientConfig（不注册该规则）是数值。
        assertTrue(json.contains("\"agentId\":\"1234567890123456789\""),
                "agentId 的值必须真的下发，不能是 null：" + json);
        // Python pydantic 是 alias="agentId"，下划线形式读不到 → 静默为 None
        assertFalse(json.contains("agent_id"), "不应出现下划线形式 agent_id：" + json);
    }

    @Test
    @DisplayName("AgentConfig 为空时各连接字段都是 null（不报异常）")
    void nullConnectionFieldsAreSafe() throws Exception {
        AgentRuntimeContext.AgentConfig config = new AgentRuntimeContext.AgentConfig(
                1L, null, null, null, null, null, null, null, null, null, null, Map.of(), null);

        String json = objectMapper.writeValueAsString(config);

        assertTrue(json.contains("agentId"), "应含 agentId：" + json);
    }

    @Test
    @DisplayName("🔴 topP 必须在顶层字段（不是塞在 extra 里），Python 靠它读模型参数")
    void topPIsTopLevelField() throws Exception {
        AgentRuntimeContext.AgentConfig config = new AgentRuntimeContext.AgentConfig(
                1L, null, null, "m", "http://x/v1", "k", "", 0.7, 0.9, 1024, "deepseek", Map.of(), null);

        String json = objectMapper.writeValueAsString(config);

        // Python 侧 pydantic 是 alias="topP"，下划线形式读不到 → 静默不生效
        assertTrue(json.contains("\"topP\""), "缺顶层 topP 字段：" + json);
        assertFalse(json.contains("top_p"), "不应出现下划线形式 top_p：" + json);
        assertTrue(json.contains("\"modelProvider\""), "缺 modelProvider 字段：" + json);
    }

    @Test
    @DisplayName("🔴 AgentTool 必须带 refId 字段（Python 侧靠它拿工作流 id）")
    void agentToolCarriesRefId() throws Exception {
        AgentRuntimeContext.AgentTool tool = new AgentRuntimeContext.AgentTool(
                "__workflow__text_summary", "生成摘要", Map.of(), 1900000000000000001L, null);

        String json = objectMapper.writeValueAsString(tool);

        assertTrue(json.contains("\"refId\""), "缺 refId 字段：" + json);
        assertTrue(json.contains("1900000000000000001"), "缺 refId 值：" + json);
        // Python 侧 pydantic 是 alias=refId，下划线形式读不到
        assertFalse(json.contains("ref_id"), "不应出现下划线形式 ref_id：" + json);
    }

    @Test
    @DisplayName("🔴 refId 在内部链路上必须是数字（Python 侧按 int 声明）")
    void refIdIsNumericOnInternalLink() throws Exception {
        // 🔴 Java→Python 用的是 WebClient 自己的 mapper（Jackson2ObjectMapperBuilder.json().build()），
        //    **不经过** JacksonConfig 的 Long→String 规则 —— 那是浏览器侧 MVC 才用的。
        //    所以内部链路的 ID 是数字，Python 侧 pydantic 才能按 int 收到。
        ObjectMapper internalMapper = new ObjectMapper();
        AgentRuntimeContext.AgentTool tool = new AgentRuntimeContext.AgentTool(
                "__workflow__text_summary", "生成摘要", Map.of(), 1900000000000000001L, null);

        String json = internalMapper.writeValueAsString(tool);

        assertTrue(json.contains("\"refId\":1900000000000000001"),
                "内部链路的 refId 应为数字：" + json);
    }

    @Test
    @DisplayName("🔴 AgentTool 必须带 pluginCode（Python 靠它精确剥出 tool.code）")
    void agentToolCarriesPluginCode() throws Exception {
        // 内置插件的 plugin.code 与 tool.code 相同，工具名是 math__calculator__math__calculator。
        // 没有 pluginCode，Python 按第一个 __ 切会得到 calculator__math__calculator，
        // 核心 F 按 (plugin_id, code) 查不到工具 → 404，且失败连流水都写不进去。
        AgentRuntimeContext.AgentTool tool = new AgentRuntimeContext.AgentTool(
                "math__calculator__math__calculator", "计算器", Map.of(),
                2000000000000000005L, "math__calculator");

        String json = objectMapper.writeValueAsString(tool);

        assertTrue(json.contains("\"pluginCode\""), "缺 pluginCode 字段：" + json);
        assertTrue(json.contains("\"math__calculator\""), "缺 pluginCode 值：" + json);
        // Python 侧 pydantic 是 alias=pluginCode，下划线形式读不到
        assertFalse(json.contains("plugin_code"), "不应出现下划线形式 plugin_code：" + json);
    }

    @Test
    @DisplayName("refId 为 null 时正常序列化（仅为容错，实际装配不会给 null）")
    void nullRefIdIsSafe() throws Exception {
        AgentRuntimeContext.AgentTool tool = new AgentRuntimeContext.AgentTool(
                "weather__get_weather", "查天气", Map.of(), null, "weather");

        String json = objectMapper.writeValueAsString(tool);

        assertTrue(json.contains("\"name\""), "应含 name：" + json);
    }

    @Test
    @DisplayName("🔴 上下文必须带 userMessageId（工具调用靠它回填 message_id）")
    void contextCarriesUserMessageId() throws Exception {
        AgentRuntimeContext ctx = new AgentRuntimeContext(
                null, null, null, null, 1790000000000000001L, "trace", 1900000000000000002L);

        String json = objectMapper.writeValueAsString(ctx);

        // Python 侧 pydantic 是 alias="userMessageId"，下划线形式读不到 → 静默拿不到
        assertTrue(json.contains("\"userMessageId\""), "缺 userMessageId 字段：" + json);
        assertFalse(json.contains("user_message_id"),
                "不应出现下划线形式 user_message_id：" + json);
        // 与 conversationId 必须是两个独立字段，不能复用
        assertTrue(json.contains("\"conversationId\""), "缺 conversationId 字段：" + json);
        // 🔴 不能是 assistantMessageId：工具流水锚在「用户哪一轮提问」上
        assertFalse(json.contains("assistantMessageId"),
                "不应出现 assistantMessageId（那是 start 帧的前端契约，不进内部链路）：" + json);
    }

    @Test
    @DisplayName("🔴 userMessageId 在内部链路上必须是数字（Python 按 int 声明）")
    void userMessageIdIsNumericOnInternalLink() throws Exception {
        // 同 refIdIsNumericOnInternalLink：Java→Python 走 WebClient 自己的 mapper，
        // 不经过 JacksonConfig 的 Long→String 规则
        ObjectMapper internalMapper = new ObjectMapper();
        AgentRuntimeContext ctx = new AgentRuntimeContext(
                null, null, null, null, null, null, 1900000000000000002L);

        String json = internalMapper.writeValueAsString(ctx);

        assertTrue(json.contains("\"userMessageId\":1900000000000000002"),
                "内部链路的 userMessageId 应为数字：" + json);
    }

    @Test
    @DisplayName("userMessageId 为 null 时正常序列化（容错，不该抛异常）")
    void nullUserMessageIdIsSafe() throws Exception {
        AgentRuntimeContext ctx = new AgentRuntimeContext(
                null, null, null, null, 1L, "t", null);

        String json = objectMapper.writeValueAsString(ctx);

        assertTrue(json.contains("\"conversationId\""), "应含 conversationId：" + json);
    }
}