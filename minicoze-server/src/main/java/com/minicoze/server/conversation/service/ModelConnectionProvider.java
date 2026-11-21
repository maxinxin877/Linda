package com.minicoze.server.conversation.service;

/**
 * 模型连接信息提供者（核心 E 预留的占位契约，等基础 D 实现）。
 *
 * 基础 D 的 model_provider / model_config 存服务商地址与 API Key（密文），核心 E 不碰这两张表。
 *
 * 解析链：agent_version.model_config_id → model_config（base_url 为空则继承
 * model_provider.base_url；api_key_cipher + api_key_iv 解密）。
 *
 * 基础 D 侧负责：停用或已软删的模型不得选用；三个 api_key_* 字段不得出现在
 * 任何出参（只给 apiKeyPrefix）。
 *
 * 关于协议：曾规定「非 openai 协议拒绝入库」，但 modelmanagement 的
 * ALLOWED_PROTOCOLS 早已放开为 {openai, anthropic}。协议必须透传到调用方——
 * 丢掉它会让 anthropic 模型按 OpenAI 的端点和鉴权去调，报 404 / 401 却看不出原因。
 */
public interface ModelConnectionProvider {

    /**
     * 按 model_config.id 取模型连接信息。
     *
     * @return 模型不存在 / 已停用 / 已软删时返回 null，由核心 E 转成 40401
     */
    ModelConnection get(Long modelConfigId);

    /**
     * 模型连接信息。
     *
     * @param baseUrl  端点根路径（不含 /chat/completions 或 /messages）
     * @param modelName 实际调用模型标识，如 qwen-plus
     * @param apiKey    明文 API Key。禁止进日志、禁止进出参
     * @param protocol  接入协议：openai / anthropic。null 按 openai 处理（历史数据）
     */
    record ModelConnection(String baseUrl, String modelName, String apiKey, String protocol) {
    }
}