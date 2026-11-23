package com.minicoze.server.conversation.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 视觉描述结果（内部接口出参）。
 *
 * 为什么用「available」而不是抛异常：Agent 没绑视觉模型是**正常配置**，
 * 不是错误。若返回 4xx/5xx，Python 侧会把整轮工具调用记成失败，
 * 模型也会以为自己调错了工具，反复重试。
 */
@Schema(description = "视觉描述结果")
public record VisionDescribeVO(

        @Schema(description = "本次是否真的做了视觉理解。false 时看 reason")
        boolean available,

        @Schema(description = "针对问题的答案；available=false 或失败时为 null")
        String text,

        @Schema(description = "不可用/失败的原因，中文，可直接回给模型看")
        String reason) {

    public static VisionDescribeVO ok(String text) {
        return new VisionDescribeVO(true, text, null);
    }

    public static VisionDescribeVO unavailable(String reason) {
        return new VisionDescribeVO(false, null, reason);
    }
}