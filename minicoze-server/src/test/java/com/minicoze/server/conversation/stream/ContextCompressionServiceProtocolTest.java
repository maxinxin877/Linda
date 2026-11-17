package com.minicoze.server.conversation.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.minicoze.server.common.model.AgentRuntimeContext.AgentConfig;

/**
 * 上下文压缩的协议分支测试。
 *
 * 与 {@link ContextCompressionServiceTest} 的分工：那个测「失败必须降级」，
 * 这个测**协议差异真的生效**。
 *
 * 为什么这个测试有必要：压缩平时不触发，只有长对话才走。
 * 如果 anthropic 下的端点/鉴权写错，表现是「长对话时压缩静默失败、退回截断」，
 * 用户只是觉得模型忘了早先的上下文，几乎不会有人把它当成 bug 报上来。
 */
@DisplayName("ContextCompressionService 协议分支")
class ContextCompressionServiceProtocolTest {

    private static final String TRACE = "a".repeat(32);

    /** 覆写 buildClient 以便注入 MockRestServiceServer */
    private static ContextCompressionService serviceWith(RestClient.Builder builder) {
        return new ContextCompressionService(1, 1, 8000, true) {
            @Override
            RestClient buildClient() {
                return builder.build();
            }
        };
    }

    private static AgentConfig config(String baseUrl, String protocol) {
        return new AgentConfig(1001L, 1L, 1L, "m",
                baseUrl, "sk-test", "", null, null, 8192, null, Map.of(), protocol);
    }

    /** 历史条目数与字符数都足够触发压缩 */
    private static List<String> history() {
        return List.of(
                "a".repeat(4000), "b".repeat(4000),
                "c".repeat(4000), "d".repeat(4000),
                "e".repeat(100), "f".repeat(100));
    }

    @Test
    @DisplayName("anthropic: 打 /v1/messages，x-api-key + anthropic-version，system 在顶层")
    void anthropicRequestShape() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        ContextCompressionService svc = serviceWith(builder);

        server.expect(requestTo("https://api.deepseek.com/anthropic/v1/messages"))
                .andExpect(header("x-api-key", "sk-test"))
                .andExpect(header("anthropic-version", "2023-06-01"))
                // system 必须在顶层：混在 messages 里会被当成普通对话轮次，
                // 摘要指令形同虚设，压出来的东西根本不是摘要
                .andExpect(jsonPath("$.system").isNotEmpty())
                .andExpect(jsonPath("$.messages[0].role").value("user"))
                .andExpect(jsonPath("$.max_tokens").isNumber())
                .andRespond(withSuccess(
                        "{\"content\":[{\"type\":\"text\",\"text\":\"这是摘要\"}]}",
                        MediaType.APPLICATION_JSON));

        var result = svc.maybeCompress(history(), null,
                config("https://api.deepseek.com/anthropic", "anthropic"), TRACE);

        server.verify();
        assertThat(result.compressed()).isTrue();
        assertThat(result.summary()).isEqualTo("这是摘要");
    }

    @Test
    @DisplayName("openai: 打 /chat/completions，Bearer，system 在 messages 内")
    void openAiRequestShape() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        ContextCompressionService svc = serviceWith(builder);

        server.expect(requestTo("https://api.deepseek.com/v1/chat/completions"))
                .andExpect(header("Authorization", "Bearer sk-test"))
                .andExpect(jsonPath("$.messages[0].role").value("system"))
                .andExpect(jsonPath("$.system").doesNotExist())
                .andRespond(withSuccess(
                        "{\"choices\":[{\"message\":{\"content\":\"摘要二\"}}]}",
                        MediaType.APPLICATION_JSON));

        var result = svc.maybeCompress(history(), null,
                config("https://api.deepseek.com/v1", "openai"), TRACE);

        server.verify();
        assertThat(result.compressed()).isTrue();
        assertThat(result.summary()).isEqualTo("摘要二");
    }

    @Test
    @DisplayName("anthropic: content 数组含 thinking 时只取 text 块")
    void anthropicSkipsThinkingBlock() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        ContextCompressionService svc = serviceWith(builder);

        server.expect(requestTo("https://api.deepseek.com/anthropic/v1/messages"))
                .andRespond(withSuccess(
                        "{\"content\":["
                                + "{\"type\":\"thinking\",\"thinking\":\"我先想想怎么摘要\"},"
                                + "{\"type\":\"text\",\"text\":\"真正的摘要\"}]}",
                        MediaType.APPLICATION_JSON));

        var result = svc.maybeCompress(history(), null,
                config("https://api.deepseek.com/anthropic", "anthropic"), TRACE);

        server.verify();
        assertThat(result.summary()).isEqualTo("真正的摘要");
        assertThat(result.summary()).doesNotContain("我先想想");
    }

    @Test
    @DisplayName("anthropic 上游 500 时降级为不压缩，不抛")
    void anthropicFailureDegrades() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        ContextCompressionService svc = serviceWith(builder);

        server.expect(requestTo("https://api.deepseek.com/anthropic/v1/messages"))
                .andRespond(org.springframework.test.web.client.response
                        .MockRestResponseCreators.withServerError());

        var result = svc.maybeCompress(history(), null,
                config("https://api.deepseek.com/anthropic", "anthropic"), TRACE);

        assertThat(result.compressed()).isFalse();
    }
}
