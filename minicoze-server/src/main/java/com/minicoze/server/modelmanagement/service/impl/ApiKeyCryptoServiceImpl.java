package com.minicoze.server.modelmanagement.service.impl;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Service;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.config.ModelProperties;
import com.minicoze.server.modelmanagement.service.ApiKeyCryptoService;

/**
 * AES-256-GCM 实现。
 *
 * <p><b>参数固定不可改</b>（改了就解不开历史密文）：
 * 算法 {@code AES/GCM/NoPadding}，密钥 32 字节，IV 12 字节，认证标签 128 位。
 *
 * <p><b>构造器 fail-fast</b>：密钥缺失 / 长度不对直接让应用启动失败，
 * 而不是等到用户点"新增模型"才 50001 —— 后者会把配置事故伪装成业务故障。
 */
@Service
public class ApiKeyCryptoServiceImpl implements ApiKeyCryptoService {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String KEY_ALGORITHM = "AES";
    private static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int PREFIX_KEEP = 4;

    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec keySpec;
    private final String fingerprintSalt;

    public ApiKeyCryptoServiceImpl(ModelProperties properties) {
        this.keySpec = new SecretKeySpec(decodeKey(properties.getApiKey().getAesKey()), KEY_ALGORITHM);
        this.fingerprintSalt = properties.getApiKey().getFingerprintSalt();
    }

    @Override
    public EncryptedApiKey encrypt(String plainApiKey) {
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, new GCMParameterSpec(TAG_BITS, iv));
            byte[] cipherText = cipher.doFinal(plainApiKey.getBytes(StandardCharsets.UTF_8));
            return new EncryptedApiKey(
                    Base64.getEncoder().encodeToString(cipherText),
                    Base64.getEncoder().encodeToString(iv),
                    prefixOf(plainApiKey),
                    fingerprintOf(plainApiKey));
        } catch (GeneralSecurityException ex) {
            // 🔴 绝不 catch 后改成明文入库
            throw new BusinessException(ErrorCode.API_KEY_ENCRYPT_FAILED, "API Key 加密失败");
        }
    }

    @Override
    public String decrypt(String cipherBase64, String ivBase64) {
        try {
            byte[] iv = Base64.getDecoder().decode(ivBase64);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, keySpec, new GCMParameterSpec(TAG_BITS, iv));
            byte[] plain = cipher.doFinal(Base64.getDecoder().decode(cipherBase64));
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            // 不打印 cipher / iv / 异常原文里的任何片段
            throw new BusinessException(ErrorCode.API_KEY_ENCRYPT_FAILED, "API Key 解密失败，请重置 Key");
        }
    }

    /** Base64 → 32 字节；为空或长度不对即启动失败 */
    private static byte[] decodeKey(String base64) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalStateException(
                    "MODEL_API_KEY_AES_KEY 未配置：API Key 加密不能降级为明文，应用拒绝启动。"
                            + "本地生成：openssl rand -base64 32");
        }
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("MODEL_API_KEY_AES_KEY 不是合法 Base64", ex);
        }
        if (raw.length != KEY_BYTES) {
            throw new IllegalStateException(
                    "MODEL_API_KEY_AES_KEY 必须是 32 字节（当前 " + raw.length + " 字节）");
        }
        return raw;
    }

    /** 展示前缀：明文前 4 位 + ****；长度不足 4 时整体打码 */
    private static String prefixOf(String plain) {
        if (plain.length() <= PREFIX_KEEP) {
            return "****";
        }
        return plain.substring(0, PREFIX_KEEP) + "****";
    }

    /** 指纹：SHA-256(明文 + "|" + 盐)，仅用于"重复 Key 提示"，不可逆 */
    private String fingerprintOf(String plain) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(
                    (plain + "|" + fingerprintSalt).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (GeneralSecurityException ex) {
            throw new BusinessException(ErrorCode.API_KEY_ENCRYPT_FAILED, "API Key 指纹计算失败");
        }
    }
}
