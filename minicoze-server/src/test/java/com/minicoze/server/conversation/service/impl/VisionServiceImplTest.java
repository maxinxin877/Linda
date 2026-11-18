package com.minicoze.server.conversation.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import com.minicoze.server.conversation.service.VisionContext;

/**
 * 视觉理解的降级契约。
 *
 * 本测试的存在理由是防回归：视觉理解是增强能力，它挂了必须是
 * 「模型看不到图」而不是「整轮对话失败」。任何一个异常漏出去，
 * 用户就会在传图后收到一条与提问毫无关系的错误。
 *
 * 为什么用纯构造、不起 Spring：这里验的是「失败路径必须返回 null 且不抛」，
 * 与容器装配无关。真实上游调用由端到端验证覆盖（会消耗额度，不适合进单测）。
 *
 * 注意：自 2026-11-17 起凭据不再是构造器参数，而是每次调用由 VisionContext
 * 传入 —— 所以这些用例改成了「构造一个没有凭据的 ctx」来验降级。
 */
@DisplayName("VisionService 降级契约")
class VisionServiceImplTest {

    private static byte[] fakeImage() {
        // 只需要非空字节：这些用例都在调用之前就返回了
        return new byte[] {(byte) 0x89, 'P', 'N', 'G'};
    }

    /** 一个可用的凭据，指向必然连不上的地址（用于验证异常被兜住） */
    private static VisionContext unreachableCtx() {
        return new VisionContext("http://127.0.0.1:1/api", "sk-test", "m", "openai");
    }

    private static VisionServiceImpl service() {
        return new VisionServiceImpl(RestClient.builder().build());
    }

    @Test
    @DisplayName("ctx 为 null（Agent 没绑视觉模型）时 available=false，直接返回 null")
    void nullContextUnavailable() {
        VisionServiceImpl service = service();

        assertThat(service.available(null)).isFalse();
        assertThat(service.describe(null, fakeImage(), "image/png", "t1")).isNull();
    }

    @Test
    @DisplayName("apiKey 为空的 ctx：available=false，不发起调用")
    void blankApiKeyUnavailable() {
        VisionServiceImpl service = service();
        VisionContext ctx = new VisionContext("https://x.invalid", "", "m", "openai");

        assertThat(service.available(ctx)).isFalse();
        assertThat(service.describe(ctx, fakeImage(), "image/png", "t1b")).isNull();
    }

    @Test
    @DisplayName("对照组：凭据齐全时 available=true（防止上面的用例因构造错误而假绿）")
    void completeContextIsAvailable() {
        assertThat(service().available(unreachableCtx())).isTrue();
    }

    @Test
    @DisplayName("图片为空时返回 null，不抛")
    void emptyImageReturnsNull() {
        VisionServiceImpl service = service();

        assertThat(service.describe(unreachableCtx(), new byte[0], "image/png", "t2")).isNull();
        assertThat(service.describe(unreachableCtx(), null, "image/png", "t2")).isNull();
    }

    @Test
    @DisplayName("图片超过 5MB 上限时返回 null 而不是把请求打出去")
    void oversizedImageReturnsNull() {
        VisionServiceImpl service = service();

        byte[] huge = new byte[5 * 1024 * 1024 + 1];
        // 不抛异常是关键：超限应该在本地拦掉，而不是发出去等上游拒绝
        assertThat(service.describe(unreachableCtx(), huge, "image/png", "t3")).isNull();
    }

    @Test
    @DisplayName("上游不可达时返回 null，绝不抛（否则整轮对话会被拖垮）")
    void upstreamFailureReturnsNull() {
        VisionServiceImpl service = service();

        String result = service.describe(unreachableCtx(), fakeImage(), "image/png", "t4");

        assertThat(result).isNull();
    }
}
