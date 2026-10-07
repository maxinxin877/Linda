package com.minicoze.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

/**
 * JWT 配置（前缀 minicoze.jwt），全部来自环境变量，禁止在代码中硬编码密钥。
 */
@Validated
@ConfigurationProperties(prefix = "minicoze.jwt")
public class JwtProperties {

    /** HS256 密钥，长度至少 32 字节（JWT_SECRET） */
    @NotBlank
    private String secret;

    /** 令牌有效期（秒，JWT_EXPIRE_SECONDS） */
    @Min(60)
    private long expireSeconds = 7200;

    /** 签发者（JWT_ISSUER），解析时会校验 */
    @NotBlank
    private String issuer = "minicoze-server";

    /** 携带令牌的请求头名（JWT_HEADER） */
    @NotBlank
    private String header = "Authorization";

    /** 令牌前缀（JWT_PREFIX），代码内会补一个空格 */
    @NotBlank
    private String prefix = "Bearer";

    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret;
    }

    public long getExpireSeconds() {
        return expireSeconds;
    }

    public void setExpireSeconds(long expireSeconds) {
        this.expireSeconds = expireSeconds;
    }

    public String getIssuer() {
        return issuer;
    }

    public void setIssuer(String issuer) {
        this.issuer = issuer;
    }

    public String getHeader() {
        return header;
    }

    public void setHeader(String header) {
        this.header = header;
    }

    public String getPrefix() {
        return prefix;
    }

    public void setPrefix(String prefix) {
        this.prefix = prefix;
    }
}
