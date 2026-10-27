package com.minicoze.server.conversation.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 外部链路入参的反序列化契约测试。
 *
 * <p>🔴 回答一个高频疑问：<b>「我只想发一句『你好』，为什么还要包 role/content？」</b>
 *
 * <p>这个疑问本身揭示的是两种链路形态的差别，不是我们设计得繁琐：
 * <ul>
 *   <li>主链路 {@code /api/conversations/chat} 的入参是<b>单条 {@code content}</b>，
 *       因为会话 id 已经指出「在哪个上下文里说话」，历史由服务端按 seq 查库拼；</li>
 *   <li>外部链路<b>不落库、不查历史</b>（{@code conversation_id} 恒 null），
 *       服务端每次看到的都是第一次 —— 调用方要带上下文，只能把历史全量塞进请求体。</li>
 * </ul>
 * 所以 {@code messages[]} 里的 {@code role} 不是给「一句你好」用的，
 * 是给「第三轮对话」用的：不带 role 服务端无法区分哪句是 AI 说的、哪句是用户说的。
 *
 * <p>真正要守住的是下面两条：单条也要能发（顺带说明不繁琐），以及
 * 退化成 {@code content} 字符串时会<b>静默变 null</b> 而不是报错 —— 后者是坑。
 */
class ApiChatRequestDTOJsonTest {

    /**
     * 🔴 必须用 Spring Boot 的 builder 构造，不能直接 {@code new ObjectMapper()}。
     *
     * <p>两者对未知字段的默认行为相反：
     * <ul>
     *   <li>裸 {@code new ObjectMapper()} —— {@code FAIL_ON_UNKNOWN_PROPERTIES = true}，
     *       遇到不认识的字段直接抛 {@code UnrecognizedPropertyException}；</li>
     *   <li>Spring Boot 的 builder —— 默认置为 {@code false}（忽略未知字段）。</li>
     * </ul>
     * 本测试断言的是<b>真实运行环境</b>（Spring MVC 用容器里的 ObjectMapper），
     * 所以必须走 builder。实测反例：用裸 mapper 断言「isPreview 被忽略」会失败，
     * 而线上 curl 传 isPreview 明明是通的 —— 差别就在这一处。
     */
    private final ObjectMapper om = Jackson2ObjectMapperBuilder.json().build();

    @Test
    @DisplayName("🔴 只说「你好」的最小请求：一条 user 消息即可，不需要 assistant / system")
    void minimalHelloRequestIsJustOneUserMessage() throws Exception {
        String json = "{\"agentId\":100,\"messages\":[{\"role\":\"user\",\"content\":\"你好\"}]}";

        ApiChatRequestDTO req = om.readValue(json, ApiChatRequestDTO.class);

        assertEquals(100L, req.agentId());
        assertEquals(1, req.messages().size(), "一句你好 = 一条消息，不多要");
        assertEquals("user", req.messages().get(0).role());
        assertEquals("你好", req.messages().get(0).content());
    }

    @Test
    @DisplayName("最小请求只有 58 字符，封装成本可忽略")
    void minimalRequestIsShort() throws Exception {
        String json = "{\"agentId\":100,\"messages\":[{\"role\":\"user\",\"content\":\"你好\"}]}";
        // 这是 SDK 内部拼的，使用者调用的是 chat("你好")，不是手写这段 JSON
        assertTrue(json.length() < 100, "实际长度=" + json.length());
    }

    @Test
    @DisplayName("🔴 退化成 content 字符串时：静默变 null，不报错 —— 这是要防的坑")
    void contentStringShapeSilentlyBecomesNull() throws Exception {
        // 有人照着主链路的 {agentId, content} 写外部调用
        String json = "{\"agentId\":100,\"content\":\"你好\"}";

        ApiChatRequestDTO req = om.readValue(json, ApiChatRequestDTO.class);

        // 🔴 不抛异常：Jackson 把未知字段 content 忽略，messages 留 null
        //    错误被推迟到 Service 层才以 40000 暴露，排查时看不出「我字段名写错了」
        assertNull(req.messages(),
                "messages 为 null 不会在反序列化时报错，而是拖到 Service 层才 40000");
        assertEquals(100L, req.agentId(), "agentId 对得上，更容易误判成「请求是对的」");
    }

    @Test
    @DisplayName("多轮历史：靠 role 区分谁说的（这才是 messages[] 的真正用途）")
    void roleDistinguishesSpeakerInMultiTurn() throws Exception {
        String json = "{\"agentId\":100,\"messages\":["
                + "{\"role\":\"user\",\"content\":\"我叫小明\"},"
                + "{\"role\":\"assistant\",\"content\":\"你好小明\"},"
                + "{\"role\":\"user\",\"content\":\"我叫什么\"}]}";

        ApiChatRequestDTO req = om.readValue(json, ApiChatRequestDTO.class);

        assertEquals(3, req.messages().size());
        assertEquals("user", req.messages().get(0).role());
        assertEquals("assistant", req.messages().get(1).role());
        assertEquals("我叫什么", req.messages().get(2).content(), "最后一条 user 才是本轮输入");
    }

    @Test
    @DisplayName("system 也能放进来（会被合并进 systemPrompt，不作为消息下发）")
    void systemMessageIsAccepted() throws Exception {
        String json = "{\"agentId\":100,\"messages\":["
                + "{\"role\":\"system\",\"content\":\"回答用中文\"},"
                + "{\"role\":\"user\",\"content\":\"你好\"}]}";

        ApiChatRequestDTO req = om.readValue(json, ApiChatRequestDTO.class);

        assertEquals(2, req.messages().size());
        assertEquals("system", req.messages().get(0).role());
    }

    @Test
    @DisplayName("D 继续传 isPreview / stream 不会报错（Jackson 忽略未知字段）")
    void unknownFieldsAreIgnored() throws Exception {
        String json = "{\"agentId\":100,\"isPreview\":true,\"stream\":true,"
                + "\"messages\":[{\"role\":\"user\",\"content\":\"你好\"}]}";

        ApiChatRequestDTO req = om.readValue(json, ApiChatRequestDTO.class);

        assertNotNull(req.messages(), "多传字段不应导致解析失败");
        assertEquals(1, req.messages().size());
    }

    @Test
    @DisplayName("单条消息只缺 role：能解析，由 @NotBlank 在 Controller 层拦成 40000")
    void missingRoleIsCaughtByValidationNotJackson() throws Exception {
        String json = "{\"agentId\":100,\"messages\":[{\"content\":\"你好\"}]}";

        ApiChatRequestDTO req = om.readValue(json, ApiChatRequestDTO.class);

        // Jackson 不校验 @NotBlank，交给 @Valid；这里只确认解析不炸
        assertEquals(1, req.messages().size());
        assertNull(req.messages().get(0).role(), "role 缺失解析为 null，由 Bean Validation 兜底");
    }
}