package com.minicoze.server.modelmanagement.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.minicoze.server.config.ModelProperties;

/**
 * AES-256-GCM 加解密（docs/13 §16.1 T1–T3）。
 *
 * <p>纯单元测试：不启动 Spring、不连库，跑得快也不受环境变量影响。
 */
class ApiKeyCryptoServiceImplTest {

    /** 32 字节 ASCII → Base64 */
    private static final String VALID_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    private static ApiKeyCryptoServiceImpl service(String aesKey, String salt) {
        ModelProperties properties = new ModelProperties();
        properties.getApiKey().setAesKey(aesKey);
        properties.getApiKey().setFingerprintSalt(salt);
        return new ApiKeyCryptoServiceImpl(properties);
    }

    @Test
    @DisplayName("加密后可解回原文，且每次 IV / 密文都不同")
    void shouldRoundTripWithFreshIv() {
        ApiKeyCryptoServiceImpl crypto = service(VALID_KEY, "salt");
        String plain = "sk-abcdefghijklmnopqrstuvwxyz";

        ApiKeyCryptoServiceImpl.EncryptedApiKey first = crypto.encrypt(plain);
        ApiKeyCryptoServiceImpl.EncryptedApiKey second = crypto.encrypt(plain);

        assertThat(crypto.decrypt(first.cipher(), first.iv())).isEqualTo(plain);
        // GCM 的 IV 必须每次不同，否则同明文同密钥会得到同密文，泄露"两个 Key 相同"
        assertThat(first.iv()).isNotEqualTo(second.iv());
        assertThat(first.cipher()).isNotEqualTo(second.cipher());
    }

    @Test
    @DisplayName("展示前缀 = 前 4 位 + ****；指纹同 Key 稳定、换盐即变")
    void shouldBuildPrefixAndFingerprint() {
        ApiKeyCryptoServiceImpl crypto = service(VALID_KEY, "salt");
        String plain = "sk-abcdefghijklmnopqrstuvwxyz";

        ApiKeyCryptoServiceImpl.EncryptedApiKey a = crypto.encrypt(plain);
        ApiKeyCryptoServiceImpl.EncryptedApiKey b = crypto.encrypt(plain);

        assertThat(a.prefix()).isEqualTo("sk-a****");
        assertThat(a.prefix()).hasSize(8);          // 对齐 api_key_prefix VARCHAR(8)
        assertThat(a.fingerprint()).hasSize(64);    // SHA-256 hex
        assertThat(a.fingerprint()).isEqualTo(b.fingerprint());
        assertThat(service(VALID_KEY, "another-salt").encrypt(plain).fingerprint())
                .isNotEqualTo(a.fingerprint());
    }

    @Test
    @DisplayName("密钥缺失 / 长度不对 → 启动即失败，不降级明文")
    void shouldFailFastOnBadKey() {
        assertThatThrownBy(() -> service(null, "salt"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MODEL_API_KEY_AES_KEY");
        assertThatThrownBy(() -> service("   ", "salt"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service(
                Base64.getEncoder().encodeToString(new byte[16]), "salt"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 字节");
        assertThatThrownBy(() -> service("not-base64!!", "salt"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("篡改密文 → 解密失败（GCM 认证标签生效）")
    void shouldRejectTamperedCipher() {
        ApiKeyCryptoServiceImpl crypto = service(VALID_KEY, "salt");
        ApiKeyCryptoServiceImpl.EncryptedApiKey encrypted = crypto.encrypt("sk-1234567890abcdef");

        byte[] raw = Base64.getDecoder().decode(encrypted.cipher());
        raw[0] = (byte) (raw[0] ^ 0xFF);
        String tampered = Base64.getEncoder().encodeToString(raw);

        assertThatThrownBy(() -> crypto.decrypt(tampered, encrypted.iv()))
                .hasMessageContaining("解密失败");
    }
}
