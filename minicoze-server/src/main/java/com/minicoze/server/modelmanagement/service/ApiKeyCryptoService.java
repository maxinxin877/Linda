package com.minicoze.server.modelmanagement.service;

import com.minicoze.server.common.exception.BusinessException;

/**
 * API Key 加解密。**只做加解密，不做校验**（格式校验在 DTO 上）。
 *
 * <p>为什么是 AES-GCM 而不是哈希：本模块的 Key 是"我去调上游"的凭据，
 * 必须能还原明文去发 {@code Authorization: Bearer}；核心 D 的 key 是"别人来调我"，
 * 只需哈希校验，两者不可混用同一策略。
 */
public interface ApiKeyCryptoService {

    /** 加密结果：密文 / IV / 展示前缀 / 查重指纹 */
    record EncryptedApiKey(String cipher, String iv, String prefix, String fingerprint) {
    }

    /**
     * 加密明文 Key。每次调用生成新的随机 IV。
     *
     * @throws BusinessException 50001（禁止降级明文）
     */
    EncryptedApiKey encrypt(String plainApiKey);

    /**
     * 解密：仅供执行面（网关）调用，**不得**在任何出参使用。
     *
     * @throws BusinessException 50001
     */
    String decrypt(String cipherBase64, String ivBase64);
}
