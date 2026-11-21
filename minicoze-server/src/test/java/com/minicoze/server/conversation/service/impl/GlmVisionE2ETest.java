package com.minicoze.server.conversation.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.minicoze.server.conversation.service.VisionContext;
import com.minicoze.server.conversation.service.VisionService;

/**
 * 视觉理解的**真实上游**验证（会消耗额度，默认跳过）。
 *
 * 为什么需要它：单测只能验降级路径，无法证明「协议对不对、模型名对不对、
 * base64 图片上游认不认」。这三件事任何一处错，功能上线就是全挂，
 * 而报错信息会被降级逻辑吞成一句 warn —— 必须真调一次才算验证过。
 *
 * 本机跑法：
 *   export RUN_VISION_E2E=true
 *   mvn test -Dtest=GlmVisionE2ETest
 *
 * 前置：.env.local 里配好 VISION_API_KEY / VISION_BASE_URL / VISION_MODEL。
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "RUN_VISION_E2E", matches = "true")
class GlmVisionE2ETest {

    @Autowired
    private VisionService visionService;

    @org.springframework.beans.factory.annotation.Value("${minicoze.vision.base-url}")
    private String baseUrl;

    @org.springframework.beans.factory.annotation.Value("${minicoze.vision.api-key}")
    private String apiKey;

    @org.springframework.beans.factory.annotation.Value("${minicoze.vision.model}")
    private String model;

    @org.springframework.beans.factory.annotation.Value("${minicoze.vision.protocol:openai}")
    private String protocol;

    @Test
    @DisplayName("真实调用：能读出图片里的文字")
    void describesRealImage() throws Exception {
        Path img = Path.of("D:/miniCoze/_e2e_img.png");
        assertThat(Files.exists(img))
                .as("测试图片不存在：先运行生成脚本").isTrue();

        byte[] bytes = Files.readAllBytes(img);
        VisionContext ctx = new VisionContext(baseUrl, apiKey, model, protocol);
        String desc = visionService.describe(ctx, bytes, "image/png", "e2e-vision-test");

        System.out.println("[E2E] 视觉描述 = " + desc);

        assertThat(desc)
                .as("应能识别出图片里的 ERROR 404 文字；返回 null 说明上游调用失败")
                .isNotNull()
                .containsIgnoringCase("404");
    }
}
