package com.minicoze.server.security;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;

import javax.crypto.SecretKey;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.minicoze.server.config.JwtProperties;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/**
 * JWT 签发与校验（HS256），密钥来自 JWT_SECRET。
 * <p>启动即校验密钥：长度不足 32 字节、或在 APP_ENV=prod 下仍使用开发默认密钥，都直接启动失败（fail-fast）。
 */
@Component
public class JwtTokenProvider {

    /** 仅用于本地开发的默认密钥；生产使用它会启动失败 */
    public static final String DEV_DEFAULT_SECRET = "minicoze-dev-only-secret-please-change-me-32bytes";

    private static final Logger log = LoggerFactory.getLogger(JwtTokenProvider.class);

    private final JwtProperties properties;
    private final SecretKey secretKey;

    public JwtTokenProvider(JwtProperties properties, @Value("${minicoze.app-env:dev}") String appEnv) {
        this.properties = properties;

        byte[] secretBytes = properties.getSecret().getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < 32) {
            throw new IllegalStateException("JWT_SECRET 长度不足：HS256 要求至少 32 字节，当前 "
                    + secretBytes.length + " 字节");
        }
        if (DEV_DEFAULT_SECRET.equals(properties.getSecret())) {
            if ("prod".equalsIgnoreCase(appEnv)) {
                throw new IllegalStateException(
                        "APP_ENV=prod 时禁止使用默认 JWT_SECRET，请通过环境变量注入真实密钥");
            }
            log.warn("[minicoze-server] 正在使用开发默认 JWT_SECRET，生产环境必须通过 JWT_SECRET 注入真实密钥");
        }
        this.secretKey = Keys.hmacShaKeyFor(secretBytes);
    }

    /**
     * 签发访问令牌，sub 存用户 ID。
     *
     * <p>🔴 刻意不签发 username 等可变属性：令牌无过期机制，改了邮箱后旧令牌里的
     * username 仍是旧值，必然与库不一致。需要用户信息走 {@code GET /api/auth/me}。
     *
     * <p>{@code tv} 是令牌版本号，认证过滤器逐请求与库中值比对：改密后 +1，
     * 此前签发的访问令牌立即失效（审查报告 P2 3.3）。
     */
    public String createToken(Long userId, List<String> roles, long tokenVersion) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(userId.toString())
                .issuer(properties.getIssuer())
                .claim("roles", roles)
                .claim("type", "access")
                .claim("tv", tokenVersion)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(properties.getExpireSeconds())))
                // 显式固定算法：jjwt 默认按密钥长度自动选 HS256/384/512，会导致换密钥时算法漂移
                .signWith(secretKey, Jwts.SIG.HS256)
                .compact();
    }

    /**
     * 签发刷新令牌；sub 与 {@code tv} 同访问令牌，额外带标准 {@code jti}。
     *
     * <p>{@code jti} 会被写进 {@code user.refresh_jti}：刷新时只认库里那一张，
     * 用过一次的旧刷新令牌立即作废（审查报告 P2 3.7）。
     */
    public String createRefreshToken(Long userId, List<String> roles, long tokenVersion, String jti) {
        Instant now = Instant.now();
        return Jwts.builder()
                .id(jti)
                .subject(userId.toString())
                .issuer(properties.getIssuer())
                .claim("roles", roles)
                .claim("type", "refresh")
                .claim("tv", tokenVersion)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(properties.getExpireSeconds() * 24)))
                .signWith(secretKey, Jwts.SIG.HS256)
                .compact();
    }

    /** 校验并解析令牌：签名错误、已过期、issuer 不匹配都会抛 {@link JwtException} */
    public Claims parseClaims(String token) throws JwtException {
        return Jwts.parser()
                .verifyWith(secretKey)
                .requireIssuer(properties.getIssuer())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public long getExpireSeconds() {
        return properties.getExpireSeconds();
    }
}
