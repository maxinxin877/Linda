package com.minicoze.server.mock;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.GlobalExceptionHandler;

/**
 * mock 模型管理接口契约测试（standalone MockMvc，不起 Spring 上下文、不连数据库）。
 *
 * <p>契约照模型管理的<b>正式列表接口</b>（review/15 §2、§6 方案 B）：
 * {@code GET /models}（分页）。出参不含任何 Key 字段，id 为字符串。
 *
 * <p>🔴 向量化不在这里：RAG 改成直连模型服务商后，走的是
 * {@link MockEmbeddingProviderController}（OpenAI 兼容协议）。
 */
@DisplayName("Mock 模型管理接口")
class MockModelServiceControllerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new MockModelServiceController())
                // 业务异常按基础层口径翻译成统一响应体（code + HTTP 状态）
                .setControllerAdvice(new GlobalExceptionHandler(new ObjectMapper()))
                .build();
    }

    @Test
    @DisplayName("列表：code=0、id 为字符串、维度/状态/类型正确、无任何 Key 字段")
    void listModels() throws Exception {
        mvc.perform(get("/mock-model-service/models").param("modelType", "embedding"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.message").value("ok"))
                .andExpect(jsonPath("$.data.total").value(4))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.pageSize").value(20))
                .andExpect(jsonPath("$.data.list").isArray())
                .andExpect(jsonPath("$.data.list[0].id").value("1900000000000000001"))
                .andExpect(jsonPath("$.data.list[0].name").value("Mock 通义千问 text-embedding-v4"))
                .andExpect(jsonPath("$.data.list[0].modelName").value("text-embedding-v4"))
                .andExpect(jsonPath("$.data.list[0].providerCode").value("mock"))
                .andExpect(jsonPath("$.data.list[0].embeddingDim").value(1024))
                .andExpect(jsonPath("$.data.list[0].status").value("active"))
                .andExpect(jsonPath("$.data.list[0].modelType").value("embedding"))
                // 🔴 出参绝不含凭据字段
                .andExpect(jsonPath("$.data.list[0].apiKey").doesNotExist())
                .andExpect(jsonPath("$.data.list[0].api_key").doesNotExist())
                .andExpect(jsonPath("$.data.list[0].api_key_cipher").doesNotExist())
                .andExpect(jsonPath("$.data.list[0].apiKeyCipher").doesNotExist())
                .andExpect(jsonPath("$.data.list[0].api_key_iv").doesNotExist())
                .andExpect(jsonPath("$.data.list[0].apiKeyIv").doesNotExist());
    }

    @Test
    @DisplayName("列表：5 条 mock 数据覆盖建库校验与委托调用的五种归类")
    void listCoversFiveCases() throws Exception {
        mvc.perform(get("/mock-model-service/models"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(5))
                .andExpect(jsonPath("$.data.list.length()").value(5))
                .andExpect(jsonPath("$.data.list[1].id").value("1900000000000000002"))
                .andExpect(jsonPath("$.data.list[1].status").value("disabled"))
                .andExpect(jsonPath("$.data.list[2].id").value("1900000000000000003"))
                .andExpect(jsonPath("$.data.list[2].embeddingDim").value(1536))
                .andExpect(jsonPath("$.data.list[3].id").value("1900000000000000004"))
                .andExpect(jsonPath("$.data.list[3].modelType").value("chat"))
                .andExpect(jsonPath("$.data.list[4].id").value("1900000000000000005"))
                .andExpect(jsonPath("$.data.list[4].status").value("disabled"));
    }

    @Test
    @DisplayName("列表：modelType=embedding 只返回 4 条，chat 模型（1900000000000000004）必须缺席")
    void embeddingTypeFilterExcludesChatModel() throws Exception {
        mvc.perform(get("/mock-model-service/models").param("modelType", "embedding"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.list.length()").value(4))
                .andExpect(jsonPath("$.data.list[0].id").value("1900000000000000001"))
                .andExpect(jsonPath("$.data.list[1].id").value("1900000000000000002"))
                .andExpect(jsonPath("$.data.list[2].id").value("1900000000000000003"))
                .andExpect(jsonPath("$.data.list[3].id").value("1900000000000000005"))
                // 🔴 chat 模型不得出现在 embedding 结果里
                .andExpect(jsonPath("$.data.list[?(@.id=='1900000000000000004')]").isEmpty())
                .andExpect(jsonPath("$.data.list[?(@.modelName=='qwen-plus')]").isEmpty());
    }

    @Test
    @DisplayName("列表：modelType=chat 只返回对话模型那一条")
    void chatTypeFilterReturnsOnlyChatModel() throws Exception {
        mvc.perform(get("/mock-model-service/models").param("modelType", "chat"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.list.length()").value(1))
                .andExpect(jsonPath("$.data.list[0].id").value("1900000000000000004"))
                .andExpect(jsonPath("$.data.list[0].modelName").value("qwen-plus"))
                .andExpect(jsonPath("$.data.list[0].modelType").value("chat"));
    }

    @Test
    @DisplayName("列表：onlyAvailable=true 只返回 active 且服务商 active 的模型")
    void onlyAvailableFilterExcludesDisabled() throws Exception {
        mvc.perform(get("/mock-model-service/models")
                        .param("modelType", "embedding")
                        .param("onlyAvailable", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.list.length()").value(2))
                .andExpect(jsonPath("$.data.list[0].id").value("1900000000000000001"))
                .andExpect(jsonPath("$.data.list[1].id").value("1900000000000000003"))
                // 停用模型与「服务商停用」模型都不得出现
                .andExpect(jsonPath("$.data.list[?(@.id=='1900000000000000002')]").isEmpty())
                .andExpect(jsonPath("$.data.list[?(@.id=='1900000000000000005')]").isEmpty());
    }

    @Test
    @DisplayName("列表：分页 —— pageSize=2 时第 2 页返回剩余条目，total 不变")
    void listIsPaginated() throws Exception {
        mvc.perform(get("/mock-model-service/models").param("page", "1").param("pageSize", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(5))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.list.length()").value(2))
                .andExpect(jsonPath("$.data.list[0].id").value("1900000000000000001"));

        mvc.perform(get("/mock-model-service/models").param("page", "3").param("pageSize", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(3))
                .andExpect(jsonPath("$.data.list.length()").value(1))
                .andExpect(jsonPath("$.data.list[0].id").value("1900000000000000005"));

        // pageSize 超过上限要被压回 100
        mvc.perform(get("/mock-model-service/models").param("pageSize", "500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pageSize").value(100));
    }

    @Test
    @DisplayName("开关默认关：未开 minicoze.mock.model-service.enabled 时不注册 mock 端点")
    void switchIsOffByDefault() {
        new ApplicationContextRunner()
                .withUserConfiguration(MockModelServiceController.class)
                .run(context -> org.assertj.core.api.Assertions.assertThat(context)
                        .doesNotHaveBean(MockModelServiceController.class));

        new ApplicationContextRunner()
                .withUserConfiguration(MockModelServiceController.class)
                .withPropertyValues("minicoze.mock.model-service.enabled=true")
                .run(context -> org.assertj.core.api.Assertions.assertThat(context)
                        .hasSingleBean(MockModelServiceController.class));
    }
}
