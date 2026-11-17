package com.minicoze.server.conversation.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 视觉理解的降级契约。
 *
 * 本测试的存在理由是防回归：视觉理解是增强能力，它挂了必须是
 * 「模型看不到图」而不是「整轮对话失败」。任何一个异常漏出去，
 * 用户就会在传图后收到一条与提问毫无关系的错误。
 *
 * 为什么用纯构造、不起 Spring：这里验的是「失败路径必须返回 null 且不抛」，
 * 与容器装配无关。真实上游调用由端到端验证覆盖（会消耗额度，不适合进单测）。
 */
@DisplayName("VisionService 降级契约")
class GlmVisionServiceImplTest {

    private static byte[] fakeImage() {
        // 只需要非空字节：这些用例都在调用之前就返回了
        return new byte[] {(byte) 0x89, 'P', 'N', 'G'};
    }

    @Test
    @DisplayName("未配置 api-key 时 available=false，不发起调用直接返回 null")
    void noApiKeyDegradesToNull() {
        GlmVisionServiceImpl service = new GlmVisionServiceImpl("", "https://x.invalid", "m", "openai", 1000);

        assertThat(service.available()).isFalse();
        assertThat(service.describe(fakeImage(), "image/png", "t1")).isNull();
    }

    @Test
    @DisplayName("图片为空时返回 null，不抛")
    void emptyImageReturnsNull() {
        GlmVisionServiceImpl service = new GlmVisionServiceImpl(
                "sk-test", "https://x.invalid", "m", "openai", 1000);

        assertThat(service.describe(new byte[0], "image/png", "t2")).isNull();
        assertThat(service.describe(null, "image/png", "t2")).isNull();
    }

    @Test
    @DisplayName("图片超过 5MB 上限时返回 null 而不是把请求打出去")
    void oversizedImageReturnsNull() {
        GlmVisionServiceImpl service = new GlmVisionServiceImpl(
                "sk-test", "https://x.invalid", "m", "openai", 1000);

        byte[] huge = new byte[5 * 1024 * 1024 + 1];
        // 不抛异常是关键：超限应该在本地拦掉，而不是发出去等上游拒绝
        assertThat(service.describe(huge, "image/png", "t3")).isNull();
    }

    @Test
    @DisplayName("上游不可达时返回 null，绝不抛（否则整轮对话会被拖垮）")
    void upstreamFailureReturnsNull() {
        // 指向一个必然连不上的地址：验证异常被就地兜住
        GlmVisionServiceImpl service = new GlmVisionServiceImpl(
                "sk-test", "http://127.0.0.1:1/api", "m", "openai", 500);

        String result = service.describe(fakeImage(), "image/png", "t4");

        assertThat(result).isNull();
    }

    @Test
    @DisplayName("对照组：配了 api-key 时 available=true（防止上面的用例因配置错误而假绿）")
    void configuredServiceIsAvailable() {
        GlmVisionServiceImpl service = new GlmVisionServiceImpl(
                "sk-test", "https://x.invalid", "m", "openai", 1000);

        assertThat(service.available()).isTrue();
    }
}
