package com.minicoze.server.conversation.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.minicoze.server.conversation.service.VisionContext;

/**
 * 视觉理解的协议分支测试。
 *
 * 与 {@link VisionServiceImplTest} 的分工：那个测降级契约（失败必须返回 null），
 * 这个测**协议差异真的生效**——端点、鉴权头、图片块结构三处按协议分流。
 *
 * 为什么必须测请求体而不是只测「有返回」：只断言「拿到了描述」的话，
 * 把图片块写成 OpenAI 格式、anthropic 协议下拿到的仍是错误结构，
 * 测试照样绿，而真实上游会 400。
 *
 * 注意：自 2026-11-17 起凭据由 VisionContext 传入，不再走构造器 ——
 * 所以每个用例都是「service 只注入 RestClient，ctx 携带端点与协议」。
 */
@DisplayName("VisionService 协议分支")
class VisionServiceImplProtocolTest {

    private static final String ANTHROPIC_BASE = "https://api.deepseek.com/anthropic";
    private static final String OPENAI_BASE = "https://open.bigmodel.cn/api/paas/v4";
    private static final byte[] IMAGE = new byte[] {(byte) 0x89, 'P', 'N', 'G'};

    private static VisionContext anthropicCtx() {
        return new VisionContext(ANTHROPIC_BASE, "sk-test", "glm-x", "anthropic");
    }

    private static VisionContext openAiCtx() {
        return new VisionContext(OPENAI_BASE, "sk-test", "glm-x", "openai");
    }

    @Test
    @DisplayName("anthropic: 打 /v1/messages，用 x-api-key 与 anthropic-version，图片走 source 块")
    void anthropicRequestShape() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        VisionServiceImpl service = new VisionServiceImpl(builder.build());

        server.expect(requestTo(ANTHROPIC_BASE + "/v1/messages"))
                .andExpect(header("x-api-key", "sk-test"))
                .andExpect(header("anthropic-version", "2023-06-01"))
                .andExpect(jsonPath("$.model").value("glm-x"))
                // Anthropic 的图片块是 {type:image, source:{type:base64, media_type, data}}
                .andExpect(jsonPath("$.messages[0].content[0].type").value("image"))
                .andExpect(jsonPath("$.messages[0].content[0].source.type").value("base64"))
                .andExpect(jsonPath("$.messages[0].content[0].source.media_type").value("image/png"))
                .andExpect(jsonPath("$.messages[0].content[0].source.data").isNotEmpty())
                // max_tokens 在 Anthropic 下必填
                .andExpect(jsonPath("$.max_tokens").isNumber())
                .andExpect(jsonPath("$.thinking.type").value("disabled"))
                .andRespond(withSuccess(
                        "{\"content\":[{\"type\":\"text\",\"text\":\"一张红色图片\"}]}",
                        MediaType.APPLICATION_JSON));

        String desc = service.describe(anthropicCtx(), IMAGE, "image/png", "t1");

        server.verify();
        assertThat(desc).isEqualTo("一张红色图片");
    }

    @Test
    @DisplayName("openai: 打 /chat/completions，用 Bearer，图片走 image_url")
    void openAiRequestShape() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        VisionServiceImpl service = new VisionServiceImpl(builder.build());

        server.expect(requestTo(OPENAI_BASE + "/chat/completions"))
                .andExpect(header("Authorization", "Bearer sk-test"))
                .andExpect(jsonPath("$.messages[0].content[0].type").value("image_url"))
                .andExpect(jsonPath("$.messages[0].content[0].image_url.url").isNotEmpty())
                // OpenAI 不带这几个 Anthropic 专属字段
                .andExpect(jsonPath("$.thinking").doesNotExist())
                .andRespond(withSuccess(
                        "{\"choices\":[{\"message\":{\"content\":\"红色图片\"}}]}",
                        MediaType.APPLICATION_JSON));

        String desc = service.describe(openAiCtx(), IMAGE, "image/jpeg", "t2");

        server.verify();
        assertThat(desc).isEqualTo("红色图片");
    }

    @Test
    @DisplayName("anthropic: content 数组先 thinking 后 text 时，只取 text，不能把思考过程当描述")
    void anthropicSkipsThinkingBlock() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        VisionServiceImpl service = new VisionServiceImpl(builder.build());

        server.expect(requestTo(ANTHROPIC_BASE + "/v1/messages"))
                .andRespond(withSuccess(
                        "{\"content\":["
                                + "{\"type\":\"thinking\",\"thinking\":\"我需要先观察图片\"},"
                                + "{\"type\":\"text\",\"text\":\"图片里有一个红色圆形\"}]}",
                        MediaType.APPLICATION_JSON));

        String desc = service.describe(anthropicCtx(), IMAGE, "image/png", "t3");

        server.verify();
        assertThat(desc).isEqualTo("图片里有一个红色圆形");
        assertThat(desc).doesNotContain("我需要先观察");
    }

    @Test
    @DisplayName("anthropic: 上游 500 时返回 null 不抛（视觉失败不能拖垮对话）")
    void anthropicFailureDegradesToNull() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        VisionServiceImpl service = new VisionServiceImpl(builder.build());

        server.expect(requestTo(ANTHROPIC_BASE + "/v1/messages"))
                .andRespond(org.springframework.test.web.client.response
                        .MockRestResponseCreators.withServerError());

        assertThat(service.describe(anthropicCtx(), IMAGE, "image/png", "t4")).isNull();
    }

    @Test
    @DisplayName("protocol=null 按 openai 处理（历史数据不能因此不可用）")
    void nullProtocolTreatedAsOpenAi() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        VisionServiceImpl service = new VisionServiceImpl(builder.build());

        server.expect(requestTo(OPENAI_BASE + "/chat/completions"))
                .andExpect(header("Authorization", "Bearer sk-test"))
                .andRespond(withSuccess(
                        "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}",
                        MediaType.APPLICATION_JSON));

        VisionContext ctx = new VisionContext(OPENAI_BASE, "sk-test", "glm-x", null);
        assertThat(service.describe(ctx, IMAGE, "image/png", "t5")).isEqualTo("ok");
        server.verify();
    }
}
