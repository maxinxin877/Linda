package com.minicoze.server.conversation.service;

 /**
 * 模型连接信息提供者（核心 E 预留的占位契约，等核心 D 实现）。
 *
 * 核心 D 的 model_provider / model_config 存着服务商地址与 API Key（密文，
 * 必须解密才能调上游），核心 E 不碰这两张表，只通过本接口取。
 *
 * 解析链：agent_version.model_config_id → model_config（base_url 为空则继承
 * model_provider.base_url；api_key_cipher + api_key_iv 解密）。
 *
 * 核心 D 侧要负责的校验：停用或已软删的模型不得被选用；非 openai 协议拒绝入库；
 * 三个 api_key_* 字段都不得出现在任何出参（只给 apiKeyPrefix）。
 */
public interface ModelConnectionProvider {

     /**
     * 按 model_config.id 取模型连接信息。
     *
     * @return 连接信息；模型不存在 / 已停用 / 已软删时返回 null，
     *         由核心 E 转成业务错误码 40401
     */
    ModelConnection get(Long modelConfigId);

     /**
     * 模型连接信息。
     *
     * @param baseUrl   OpenAI 兼容端点（不含 /chat/completions）
     * @param modelName 实际调用模型标识，如 qwen-plus
     * @param apiKey    明文 API Key。⚠️ 禁止进日志、禁止进出参
     */
    record ModelConnection(String baseUrl, String modelName, String apiKey) {
    }
}
