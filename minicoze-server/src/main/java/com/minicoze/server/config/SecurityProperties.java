package com.minicoze.server.config;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 鉴权配置（前缀 minicoze.security）。
 */
@ConfigurationProperties(prefix = "minicoze.security")
public class SecurityProperties {

    /** 鉴权总开关（AUTH_ENABLED）：false 时所有接口放行，仅限联调/压测 */
    private boolean enabled = true;

    /** 免鉴权白名单，路径**不含** context-path(/api) 前缀 */
    private List<String> permitAll = new ArrayList<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<String> getPermitAll() {
        return permitAll;
    }

    public void setPermitAll(List<String> permitAll) {
        this.permitAll = permitAll;
    }
}
