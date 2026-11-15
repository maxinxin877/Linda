package com.minicoze.server.modelmanagement.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.modelmanagement.entity.ModelConfigEntity;
import com.minicoze.server.modelmanagement.entity.ModelProviderEntity;
import com.minicoze.server.modelmanagement.vo.ModelConfigVO;
import com.minicoze.server.modelmanagement.vo.ModelProviderVO;

/**
 * 出参白名单与时间格式（docs/13 §16.1 T8）。
 *
 * <p>这是本模块最重要的一条"防回归"测试：
 * 只要有人往 VO 里加了密钥字段，序列化结果里就会出现 {@code apiKeyIv} / {@code apiKeyCipher} 等键，
 * 这里立刻红。比 code review 更可靠。
 */
class ModelVoAssemblerTest {

    /**
     * 与 Spring Boot 的 ObjectMapper 行为对齐：注册 JavaTimeModule，
     * 并按 Spring Boot 的默认值关闭 {@code WRITE_DATES_AS_TIMESTAMPS}
     * （裸 ObjectMapper 默认把时间写成 epoch 数字，见 Jackson 文档）。
     */
    private final ObjectMapper objectMapper = new ObjectMapper()
            .findAndRegisterModules()
            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private static ModelConfigEntity sampleConfig() {
        ModelConfigEntity e = new ModelConfigEntity();
        e.setId(1900000000000002001L);
        e.setProviderCode("deepseek");
        e.setName("DeepSeek 生产环境");
        e.setModelName("deepseek-chat");
        e.setModelType("chat");
        e.setBaseUrl("https://api.deepseek.com/v1");
        e.setApiKeyCipher("Y2lwaGVy");
        e.setApiKeyIv("aXZpdml2aXZpdg==");
        e.setApiKeyPrefix("sk-a****");
        e.setApiKeyFingerprint("f".repeat(64));
        e.setApiKeyUpdatedAt(LocalDateTime.of(2026, 10, 15, 10, 0));
        e.setStatus("active");
        e.setRemark("生产环境专用");
        e.setCreatedBy(1L);
        e.setCreatedAt(LocalDateTime.of(2026, 10, 15, 10, 0));
        e.setUpdatedAt(LocalDateTime.of(2026, 10, 15, 10, 0));
        return e;
    }

    @Test
    @DisplayName("🔴 模型配置出参只含 apiKeyPrefix，不含任何密文 / IV / 指纹")
    void shouldNotLeakSecrets() throws Exception {
        String json = objectMapper.writeValueAsString(
                ModelVoAssembler.config(sampleConfig(), "DeepSeek（深度求索）"));

        assertThat(json).contains("\"apiKeyPrefix\":\"sk-a****\"");
        assertThat(json)
                .as("出参泄露了密钥材料")
                .doesNotContain("\"apiKey\":")
                .doesNotContain("apiKeyCipher")
                .doesNotContain("apiKeyIv")
                .doesNotContain("apiKeyFingerprint")
                .doesNotContain("Y2lwaGVy");
    }

    @Test
    @DisplayName("时间出参带 +08:00 偏移；id 为字符串")
    void shouldFormatTimeAndId() throws Exception {
        String json = objectMapper.writeValueAsString(
                ModelVoAssembler.config(sampleConfig(), "DeepSeek（深度求索）"));

        assertThat(json).contains("\"createdAt\":\"2026-10-15T10:00:00+08:00\"");
        assertThat(json).contains("\"id\":\"1900000000000002001\"");
    }

    @Test
    @DisplayName("服务商出参：内置标记、建议模型名、自定义服务商建议为空")
    void shouldAssembleProvider() {
        ModelProviderEntity builtin = new ModelProviderEntity();
        builtin.setId(1900000000000001001L);
        builtin.setCode("deepseek");
        builtin.setName("DeepSeek（深度求索）");
        builtin.setProtocol("openai");
        builtin.setBaseUrl("https://api.deepseek.com/v1");
        builtin.setIsBuiltin(Boolean.TRUE);
        builtin.setStatus("active");
        builtin.setCreatedAt(LocalDateTime.of(2026, 10, 15, 10, 0));

        ModelProviderVO vo = ModelVoAssembler.provider(builtin);
        assertThat(vo.isBuiltin()).isTrue();
        assertThat(vo.suggestedModels()).containsExactly("deepseek-chat");
        assertThat(vo.createdAt().getOffset().getTotalSeconds()).isEqualTo(8 * 3600);

        builtin.setCode("my-custom");
        assertThat(ModelVoAssembler.provider(builtin).suggestedModels()).isEmpty();
    }

    @Test
    @DisplayName("embedding 建议统一 text-embedding-v4（Q5 结论）")
    void shouldSuggestEmbeddingModel() {
        ModelProviderEntity provider = new ModelProviderEntity();
        provider.setCode("siliconflow");
        provider.setIsBuiltin(Boolean.TRUE);
        provider.setStatus("active");

        assertThat(ModelVoAssembler.provider(provider).suggestedModels())
                .containsExactly("text-embedding-v4");
    }

    @Test
    @DisplayName("火山引擎建议同时覆盖 vision / video / embedding 三类模型标识")
    void shouldSuggestVolcengineModels() {
        ModelProviderEntity provider = new ModelProviderEntity();
        provider.setCode("volcengine");
        provider.setIsBuiltin(Boolean.TRUE);
        provider.setStatus("active");

        // 建议仅是前端联想，不参与校验；这里只保证三条都来自火山方舟且都带版本日期
        assertThat(ModelVoAssembler.provider(provider).suggestedModels())
                .containsExactly(
                        "doubao-seed-1-6-250615",
                        "doubao-seedance-1-0-pro-250528",
                        "doubao-embedding-large-text-250515");
    }
}
