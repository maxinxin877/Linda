package com.minicoze.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 模型管理配置（minicoze.model.*）。
 *
 * <p>与 {@link InternalTokenProperties} 同一原则：**密钥缺失不降级**。
 * {@code api-key.aes-key} 为空时由 {@code ApiKeyCryptoServiceImpl} 构造器直接抛异常，
 * 应用起不来 —— 绝不能"没配密钥就存明文"。
 *
 * @see com.minicoze.server.modelmanagement.service.impl.ApiKeyCryptoServiceImpl
 */
@Component
@ConfigurationProperties(prefix = "minicoze.model")
public class ModelProperties {

    private final ApiKey apiKey = new ApiKey();
    private final Security security = new Security();
    private final Probe probe = new Probe();

    public ApiKey getApiKey() {
        return apiKey;
    }

    public Security getSecurity() {
        return security;
    }

    public Probe getProbe() {
        return probe;
    }

    /** API Key 加密相关 */
    public static class ApiKey {

        /** Base64 编码的 32 字节 AES 主密钥；只来自环境变量，禁止入库 / 进仓库 */
        private String aesKey;

        /** 指纹盐，只影响"重复 Key 提示"，不是加密密钥 */
        private String fingerprintSalt = "minicoze-model-fp-v1";

        public String getAesKey() {
            return aesKey;
        }

        public void setAesKey(String aesKey) {
            this.aesKey = aesKey;
        }

        public String getFingerprintSalt() {
            return fingerprintSalt;
        }

        public void setFingerprintSalt(String fingerprintSalt) {
            this.fingerprintSalt = fingerprintSalt;
        }
    }


    /** 入站 URL 安全策略 */
    public static class Security {

        /**
         * 是否允许 http 与内网 / 回环地址。
         * <p>🔴 默认 false。只有本地用 mock 模型服务联调时才置 true，生产必须 false。
         */
        private boolean allowPrivateBaseUrl = false;

        public boolean isAllowPrivateBaseUrl() {
            return allowPrivateBaseUrl;
        }

        public void setAllowPrivateBaseUrl(boolean allowPrivateBaseUrl) {
            this.allowPrivateBaseUrl = allowPrivateBaseUrl;
        }
    }

    /** 连通性探活（POST /models/{id}/test） */
    public static class Probe {

        private int connectTimeoutMs = 3000;

        /** 探活读超时：比业务调用短，用户点了按钮在等 */
        private int readTimeoutMs = 10000;

        /** 同一模型的探活最小间隔，防狂点把 Key 打爆 */
        private long minIntervalMs = 5000L;

        public int getConnectTimeoutMs() {
            return connectTimeoutMs;
        }

        public void setConnectTimeoutMs(int connectTimeoutMs) {
            this.connectTimeoutMs = connectTimeoutMs;
        }

        public int getReadTimeoutMs() {
            return readTimeoutMs;
        }

        public void setReadTimeoutMs(int readTimeoutMs) {
            this.readTimeoutMs = readTimeoutMs;
        }

        public long getMinIntervalMs() {
            return minIntervalMs;
        }

        public void setMinIntervalMs(long minIntervalMs) {
            this.minIntervalMs = minIntervalMs;
        }
    }
}
