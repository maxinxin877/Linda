package com.minicoze.server.mock;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * mock 模型服务商接口契约测试（standalone MockMvc）。
 *
 * <p>🔴 <b>报文必须是 OpenAI 兼容格式</b>（{@code data[].embedding}），
 * <b>不套</b> {@code Result{code,message,data}} 外壳 —— 直连客户端按 OpenAI 协议解析，
 * 套了外壳就解不出向量。
 */
@DisplayName("Mock 模型服务商接口")
class MockEmbeddingProviderControllerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new MockEmbeddingProviderController()).build();
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
            embed(String body) {
        return post("/mock-model-service/provider/v1/embeddings")
                .header("Authorization", "Bearer " + MockEmbeddingCredentialProvider.MOCK_API_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    @Test
    @DisplayName("正常：data[].embedding 维度 = 模型维度，条数与 input 一致")
    void embeddingsAreOpenAiCompatible() throws Exception {
        mvc.perform(embed("""
                        {"model":"text-embedding-v4","input":["退货政策怎么申请","退款到账时间"]}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].index").value(0))
                .andExpect(jsonPath("$.data[0].embedding.length()").value(1024))
                .andExpect(jsonPath("$.data[1].embedding.length()").value(1024))
                // 🔴 不能套 Result 外壳：顶层就是 data
                .andExpect(jsonPath("$.code").doesNotExist());
    }

    @Test
    @DisplayName("1536 维模型返回 1536 维向量")
    void dimensionFollowsModel() throws Exception {
        mvc.perform(embed("""
                        {"model":"text-embedding-v3","input":["退货政策"]}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].embedding.length()").value(1536));
    }

    @Test
    @DisplayName("Key 不对 → 401（直连侧不可重试）")
    void badKeyIsUnauthorized() throws Exception {
        mvc.perform(post("/mock-model-service/provider/v1/embeddings")
                        .header("Authorization", "Bearer wrong-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"model":"text-embedding-v4","input":["x"]}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("缺 Authorization → 401")
    void missingKeyIsUnauthorized() throws Exception {
        mvc.perform(post("/mock-model-service/provider/v1/embeddings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"model":"text-embedding-v4","input":["x"]}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("model 缺失 / 未知 / 非 embedding 类型 → 400")
    void invalidModelIsBadRequest() throws Exception {
        mvc.perform(embed("""
                        {"input":["x"]}
                        """))
                .andExpect(status().isBadRequest());

        mvc.perform(embed("""
                        {"model":"no-such-model","input":["x"]}
                        """))
                .andExpect(status().isBadRequest());

        mvc.perform(embed("""
                        {"model":"qwen-plus","input":["你好"]}
                        """))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("input 缺失或为空 → 400")
    void invalidInputIsBadRequest() throws Exception {
        mvc.perform(embed("""
                        {"model":"text-embedding-v4"}
                        """))
                .andExpect(status().isBadRequest());

        mvc.perform(embed("""
                        {"model":"text-embedding-v4","input":[]}
                        """))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("开关默认关：未开 minicoze.mock.model-service.enabled 时不注册服务商端点")
    void switchIsOffByDefault() {
        new ApplicationContextRunner()
                .withUserConfiguration(MockEmbeddingProviderController.class)
                .run(context -> org.assertj.core.api.Assertions.assertThat(context)
                        .doesNotHaveBean(MockEmbeddingProviderController.class));

        new ApplicationContextRunner()
                .withUserConfiguration(MockEmbeddingProviderController.class)
                .withPropertyValues("minicoze.mock.model-service.enabled=true")
                .run(context -> org.assertj.core.api.Assertions.assertThat(context)
                        .hasSingleBean(MockEmbeddingProviderController.class));
    }
}
