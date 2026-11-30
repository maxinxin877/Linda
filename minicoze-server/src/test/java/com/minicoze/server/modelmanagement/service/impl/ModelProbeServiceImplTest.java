package com.minicoze.server.modelmanagement.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.config.ModelProperties;
import com.minicoze.server.modelmanagement.entity.ModelConfigEntity;
import com.minicoze.server.modelmanagement.entity.ModelProviderEntity;
import com.minicoze.server.modelmanagement.mapper.ModelConfigMapper;
import com.minicoze.server.modelmanagement.mapper.ModelProviderMapper;
import com.minicoze.server.modelmanagement.service.ApiKeyCryptoService;
import com.minicoze.server.modelmanagement.vo.ModelProbeResultVO;

/**
 * 探活单元测试（docs/17 §8）。
 *
 * <p>用 {@link MockRestServiceServer} 绑到 {@code RestClient.Builder}，不需要真上游、不需要数据库；
 * Mapper / 加密服务用 Mockito 替身。
 */
class ModelProbeServiceImplTest {

    private static final String BASE_URL = "https://api.deepseek.com/v1";

    private MockRestServiceServer server;
    private ModelConfigMapper configMapper;
    private ModelProviderMapper providerMapper;
    private ModelProperties properties;
    private ModelProbeServiceImpl service;

    @BeforeEach
    void setUp() {
        configMapper = mock(ModelConfigMapper.class);
        providerMapper = mock(ModelProviderMapper.class);
        ApiKeyCryptoService crypto = mock(ApiKeyCryptoService.class);
        when(crypto.decrypt("cipher", "iv")).thenReturn("sk-test-key");

        properties = new ModelProperties();
        properties.getProbe().setMinIntervalMs(0L);   // 单测里默认关掉频控

        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        service = new ModelProbeServiceImpl(
                configMapper, providerMapper, crypto, properties, builder.build());
    }

    @Test
    @DisplayName("chat 探活成功：max_tokens=1、stream=false、Bearer 头正确")
    void shouldProbeChatSuccess() {
        when(configMapper.selectAliveById(1L)).thenReturn(chatConfig());
        when(providerMapper.selectAliveByCode("deepseek")).thenReturn(provider("active"));
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andExpect(header("Authorization", "Bearer sk-test-key"))
                .andExpect(jsonPath("$.max_tokens").value(1))
                .andExpect(jsonPath("$.stream").value(false))
                .andRespond(withSuccess(
                        "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"pong\"}}]}",
                        MediaType.APPLICATION_JSON));

        ModelProbeResultVO result = service.probe(1L, 100L);

        assertThat(result.ok()).isTrue();
        assertThat(result.reason()).isEqualTo("OK");
        assertThat(result.message()).isEqualTo("连接正常");
        assertThat(result.httpStatus()).isEqualTo(200);
        assertThat(result.testedAt().getOffset().getTotalSeconds()).isEqualTo(8 * 3600);
        server.verify();
    }

    @Test
    @DisplayName("上游 401 → ok=false / UNAUTHORIZED，且 message 不回显 Key")
    void shouldMapUnauthorized() {
        when(configMapper.selectAliveById(1L)).thenReturn(chatConfig());
        when(providerMapper.selectAliveByCode("deepseek")).thenReturn(provider("active"));
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":{\"message\":\"Incorrect API key sk-test-key\"}}"));

        ModelProbeResultVO result = service.probe(1L, 100L);

        assertThat(result.ok()).isFalse();
        assertThat(result.reason()).isEqualTo("UNAUTHORIZED");
        assertThat(result.httpStatus()).isEqualTo(401);
        assertThat(result.message()).doesNotContain("sk-test-key");
        server.verify();
    }

    @Test
    @DisplayName("embedding 维度不一致 → BAD_RESPONSE，message 带两个维度")
    void shouldDetectDimensionMismatch() {
        when(configMapper.selectAliveById(2L)).thenReturn(embeddingConfig(1024));
        when(providerMapper.selectAliveByCode("qwen")).thenReturn(provider("active"));
        server.expect(requestTo("https://dashscope.aliyuncs.com/compatible-mode/v1/embeddings"))
                // 反向断言：请求体里不应再出现 dimensions。
                // 该参数各服务商支持度不同（siliconflow 收到即 400），
                // 维度是否正确改为靠校验返回向量长度来保证，见下面的 BAD_RESPONSE 断言。
                .andExpect(jsonPath("$.dimensions").doesNotExist())
                .andRespond(withSuccess("{\"data\":[{\"embedding\":[0.1,0.2,0.3]}]}",
                        MediaType.APPLICATION_JSON));

        ModelProbeResultVO result = service.probe(2L, 100L);

        // 关键断言：不传 dimensions 之后，维度漂移仍然能被发现
        assertThat(result.ok()).isFalse();
        assertThat(result.reason()).isEqualTo("BAD_RESPONSE");
        assertThat(result.message()).contains("3").contains("1024");
    }

    @Test
    @DisplayName("停用模型仍可探活：ok=true + reason=MODEL_DISABLED")
    void shouldAllowProbeOnDisabledModel() {
        ModelConfigEntity config = chatConfig();
        config.setStatus("disabled");
        when(configMapper.selectAliveById(1L)).thenReturn(config);
        when(providerMapper.selectAliveByCode("deepseek")).thenReturn(provider("active"));
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess("{\"choices\":[{}]}", MediaType.APPLICATION_JSON));

        ModelProbeResultVO result = service.probe(1L, 100L);

        assertThat(result.ok()).isTrue();
        assertThat(result.reason()).isEqualTo("MODEL_DISABLED");
        assertThat(result.message()).contains("已停用");
    }

    @Test
    @DisplayName("服务商停用优先于模型停用")
    void shouldPreferProviderDisabled() {
        ModelConfigEntity config = chatConfig();
        config.setStatus("disabled");
        when(configMapper.selectAliveById(1L)).thenReturn(config);
        when(providerMapper.selectAliveByCode("deepseek")).thenReturn(provider("disabled"));
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess("{\"choices\":[{}]}", MediaType.APPLICATION_JSON));

        assertThat(service.probe(1L, 100L).reason()).isEqualTo("PROVIDER_DISABLED");
    }

    @Test
    @DisplayName("他人创建 → 40300，不发请求")
    void shouldRejectNonOwner() {
        when(configMapper.selectAliveById(1L)).thenReturn(chatConfig());   // createdBy=100

        assertThatThrownBy(() -> service.probe(1L, 999L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("内部调用跳过 owner 校验（核心 A 场景）")
    void shouldAllowInternalCall() {
        when(configMapper.selectAliveById(1L)).thenReturn(chatConfig());   // createdBy=100
        when(providerMapper.selectAliveByCode("deepseek")).thenReturn(provider("active"));
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess("{\"choices\":[{}]}", MediaType.APPLICATION_JSON));

        // 不走 probe(id, userId)，因此没有 40300
        assertThat(service.probeForInternal(1L).ok()).isTrue();
    }

    @Test
    @DisplayName("5 秒内重复探活 → 42900，且第二次不发请求")
    void shouldRejectTooFrequent() {
        properties.getProbe().setMinIntervalMs(5000L);
        when(configMapper.selectAliveById(1L)).thenReturn(chatConfig());
        when(providerMapper.selectAliveByCode("deepseek")).thenReturn(provider("active"));
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess("{\"choices\":[{}]}", MediaType.APPLICATION_JSON));

        service.probe(1L, 100L);

        assertThatThrownBy(() -> service.probe(1L, 100L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.RATE_LIMITED.getCode());
        server.verify();   // 只有一次请求
    }

    @Test
    @DisplayName("baseUrl 已是完整端点 → 不拼成 /embeddings/embeddings")
    void shouldNotDoubleAppendEmbeddingsPath() {
        // 复现真实配置：用户把完整端点直接填进了 base_url。
        // 修复前探活会请求 .../v1/embeddings/embeddings，上游回 404，
        // 界面显示「上游不认识该模型标识」，完全看不出是 URL 拼错。
        ModelConfigEntity config = embeddingConfig(1024);
        config.setBaseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1/embeddings");
        when(configMapper.selectAliveById(2L)).thenReturn(config);
        when(providerMapper.selectAliveByCode("qwen")).thenReturn(provider("active"));

        // 期望只打一次请求，且路径没有重复段；若实现拼了两次，wiremock 会因未匹配而失败
        server.expect(requestTo("https://dashscope.aliyuncs.com/compatible-mode/v1/embeddings"))
                .andRespond(withSuccess(
                        "{\"data\":[{\"embedding\":[" + vectorOf(1024) + "]}]}",
                        MediaType.APPLICATION_JSON));

        ModelProbeResultVO result = service.probe(2L, 100L);

        assertThat(result.ok()).isTrue();
        assertThat(result.reason()).isEqualTo("OK");
        server.verify();
    }

    @Test
    @DisplayName("baseUrl 带结尾斜杠 → 归一后仍只拼一次 /embeddings")
    void shouldTrimTrailingSlashBeforeAppending() {
        ModelConfigEntity config = embeddingConfig(1024);
        config.setBaseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1/");
        when(configMapper.selectAliveById(2L)).thenReturn(config);
        when(providerMapper.selectAliveByCode("qwen")).thenReturn(provider("active"));
        server.expect(requestTo("https://dashscope.aliyuncs.com/compatible-mode/v1/embeddings"))
                .andRespond(withSuccess(
                        "{\"data\":[{\"embedding\":[" + vectorOf(1024) + "]}]}",
                        MediaType.APPLICATION_JSON));

        ModelProbeResultVO result = service.probe(2L, 100L);

        assertThat(result.ok()).isTrue();
        server.verify();
    }

    @Test
    @DisplayName("rerank 探活：直接给 UNSUPPORTED，一次上游都不打（各厂商 /rerank 字段不一致）")
    void shouldReportUnsupportedForRerank() {
        when(configMapper.selectAliveById(5L)).thenReturn(rerankConfig());
        when(providerMapper.selectAliveByCode("deepseek")).thenReturn(provider("active"));

        ModelProbeResultVO result = service.probe(5L, 100L);

        assertThat(result.ok()).isFalse();
        assertThat(result.reason()).isEqualTo("UNSUPPORTED");
        assertThat(result.message()).contains("重排");
        assertThat(result.httpStatus()).isNull();
    }

    @Test
    @DisplayName("video 探活：直接给 UNSUPPORTED，一次上游都不打（避免白烧配额）")
    void shouldReportUnsupportedForVideo() {
        when(configMapper.selectAliveById(3L)).thenReturn(videoConfig());
        when(providerMapper.selectAliveByCode("volcengine")).thenReturn(provider("active"));

        ModelProbeResultVO result = service.probe(3L, 100L);

        assertThat(result.ok()).isFalse();
        assertThat(result.reason()).isEqualTo("UNSUPPORTED");
        assertThat(result.message()).contains("异步任务");
        assertThat(result.httpStatus()).isNull();
        // 没有任何预期请求还 verify 通过 = 确实没打上游
        server.verify();
    }

    @Test
    @DisplayName("vision 探活：复用 /chat/completions（多模态模型同样走对话协议）")
    void shouldProbeVisionViaChatEndpoint() {
        when(configMapper.selectAliveById(4L)).thenReturn(visionConfig());
        when(providerMapper.selectAliveByCode("volcengine")).thenReturn(provider("active"));
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess(
                        "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"pong\"}}]}",
                        MediaType.APPLICATION_JSON));

        ModelProbeResultVO result = service.probe(4L, 100L);

        assertThat(result.ok()).isTrue();
        assertThat(result.modelType()).isEqualTo("vision");
        server.verify();
    }

    // ------------------------------------------------------------------

    /** Anthropic 协议：POST /messages，头是 x-api-key + anthropic-version（没有 Bearer） */
    @Test
    @DisplayName("anthropic 探活：打 /messages，带 x-api-key 与 anthropic-version")
    void shouldProbeAnthropicMessages() {
        when(configMapper.selectAliveById(5L)).thenReturn(anthropicConfig());
        when(providerMapper.selectAliveByCode("deepseek")).thenReturn(anthropicProvider("active"));
        server.expect(requestTo(BASE_URL + "/messages"))
                .andExpect(header("x-api-key", "sk-test-key"))
                .andExpect(header("anthropic-version", "2023-06-01"))
                .andExpect(jsonPath("$.max_tokens").value(1))
                .andRespond(withSuccess(
                        "{\"content\":[{\"type\":\"text\",\"text\":\"pong\"}]}",
                        MediaType.APPLICATION_JSON));

        ModelProbeResultVO result = service.probe(5L, 100L);

        assertThat(result.ok()).isTrue();
        assertThat(result.reason()).isEqualTo("OK");
        server.verify();
    }

    @Test
    @DisplayName("anthropic + embedding：直接 UNSUPPORTED，不打上游（该协议没有向量接口）")
    void shouldReportUnsupportedForAnthropicEmbedding() {
        when(configMapper.selectAliveById(6L)).thenReturn(anthropicEmbeddingConfig());
        when(providerMapper.selectAliveByCode("deepseek")).thenReturn(anthropicProvider("active"));

        ModelProbeResultVO result = service.probe(6L, 100L);

        assertThat(result.ok()).isFalse();
        assertThat(result.reason()).isEqualTo("UNSUPPORTED");
        assertThat(result.message()).contains("向量");
        server.verify();
    }

    // ------------------------------------------------------------------

    /** 生成 n 维全 0.1 的向量字面量，用于构造足够的响应体 */
    private static String vectorOf(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(',');
            sb.append("0.1");
        }
        return sb.toString();
    }

    private static ModelConfigEntity chatConfig() {
        ModelConfigEntity config = new ModelConfigEntity();
        config.setId(1L);
        config.setProviderCode("deepseek");
        config.setModelName("deepseek-chat");
        config.setModelType("chat");
        config.setStatus("active");
        config.setBaseUrl(null);            // 走服务商默认地址
        config.setApiKeyCipher("cipher");
        config.setApiKeyIv("iv");
        config.setCreatedBy(100L);
        config.setCreatedAt(LocalDateTime.now());
        return config;
    }

    private static ModelConfigEntity embeddingConfig(int dim) {
        ModelConfigEntity config = chatConfig();
        config.setId(2L);
        config.setProviderCode("qwen");
        config.setModelName("text-embedding-v4");
        config.setModelType("embedding");
        config.setEmbeddingDim(dim);
        config.setBaseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1");
        return config;
    }

    /** 视频生成模型：volcengine，没有同步探活端点 */
    private static ModelConfigEntity videoConfig() {
        ModelConfigEntity config = chatConfig();
        config.setId(3L);
        config.setProviderCode("volcengine");
        config.setModelName("doubao-seedance-1-0-pro-250528");
        config.setModelType("video");
        return config;
    }

    /** 重排模型：走 /rerank，各厂商字段不一致，没有统一探活口径 */
    private static ModelConfigEntity rerankConfig() {
        ModelConfigEntity config = chatConfig();
        config.setId(5L);
        config.setModelName("BAAI/bge-reranker-v2-m3");
        config.setModelType("rerank");
        return config;
    }

    /** 视觉理解模型：volcengine，协议与 chat 相同（多模态消息） */
    private static ModelConfigEntity visionConfig() {
        ModelConfigEntity config = chatConfig();
        config.setId(4L);
        config.setProviderCode("volcengine");
        config.setModelName("doubao-seed-1-6-250615");
        config.setModelType("vision");
        return config;
    }

    private static ModelProviderEntity provider(String status) {
        ModelProviderEntity provider = new ModelProviderEntity();
        provider.setCode("deepseek");
        provider.setName("DeepSeek（深度求索）");
        provider.setBaseUrl(BASE_URL);
        provider.setProtocol("openai");
        provider.setStatus(status);
        return provider;
    }

    /** Anthropic 协议：baseUrl 里含 /v1，探活拼 /messages */
    private static ModelProviderEntity anthropicProvider(String status) {
        ModelProviderEntity provider = provider(status);
        provider.setProtocol("anthropic");
        return provider;
    }

    private static ModelConfigEntity anthropicConfig() {
        ModelConfigEntity config = chatConfig();
        config.setId(5L);
        config.setModelName("claude-sonnet-4-5");
        return config;
    }

    private static ModelConfigEntity anthropicEmbeddingConfig() {
        ModelConfigEntity config = embeddingConfig(1024);
        config.setId(6L);
        config.setProviderCode("deepseek");
        return config;
    }
}
