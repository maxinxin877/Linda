package com.minicoze.server.conversation.service;

/**
 * 一次视觉调用所需的模型凭据。
 *
 * 为什么打包成对象而不是四个散参：这个结构已经被改过一次 —— 最初只有
 * baseUrl / apiKey / model，接入 Anthropic 时又多出 protocol。散参意味着
 * 每加一个字段就要改所有调用点的签名，对象只需加一个字段。后续若再加
 * （比如 anthropic 的 beta 头），同样只动这里。
 *
 * 🔴 apiKey 是明文：本对象只在内存中流转，不得落库、不得打日志、不得回传前端。
 * 与 {@code ModelCredentialsVO} 同一口径。
 *
 * @param baseUrl  端点根路径（不含 /chat/completions 或 /messages）
 * @param apiKey   明文 API Key
 * @param model    模型标识，如 glm-4.6v-flashx
 * @param protocol 接入协议：openai / anthropic。null 按 openai 处理
 */
public record VisionContext(String baseUrl, String apiKey, String model, String protocol) {
}
