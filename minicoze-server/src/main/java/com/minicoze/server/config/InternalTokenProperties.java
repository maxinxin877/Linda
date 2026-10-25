package com.minicoze.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 内部通道配置（Java↔Python）。
 *
 * <p><b>🔴 token 未配置时必须启动失败</b>（见构造器）。绝不能「未配置则放行」——
 * 那是把生产环境一键洞开：任何人绕过 Nginx 直连容器内网就能调内部接口。
 * 与 {@code JwtTokenProvider} 对开发默认密钥的处理是同一条原则。
 *
 * <p>配置来源（{@code application.yml}）：
 * <pre>
 * minicoze:
 *   internal:
 *     token: ${AGENT_INTERNAL_TOKEN:}
 * </pre>
 */
@Component
@ConfigurationProperties(prefix = "minicoze.internal")
public class InternalTokenProperties {

    /** 内部通道令牌。生产必须通过环境变量 {@code AGENT_INTERNAL_TOKEN} 注入。 */
    private String token;

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
    }

    /** 是否已配置。空串与 null 都视为未配置。 */
    public boolean isConfigured() {
        return token != null && !token.isBlank();
    }

    /**
     * fail-fast 校验。
     *
     * @param appEnv {@code minicoze.app-env}
     * @throws IllegalStateException 未配置时抛出，阻断启动
     */
    public void validate(String appEnv) {
        if (isConfigured()) {
            return;
        }
        String hint = "dev".equalsIgnoreCase(appEnv)
                ? "本地调试可临时设置环境变量 AGENT_INTERNAL_TOKEN，或临时设置 AUTH_ENABLED=false 绕开安全链"
                : "请通过环境变量 AGENT_INTERNAL_TOKEN 注入真实令牌";
        throw new IllegalStateException(
                "AGENT_INTERNAL_TOKEN 未配置：内部通道鉴权不能降级放行，否则外部可绕过 Nginx 直连内部接口。" + hint);
    }
}