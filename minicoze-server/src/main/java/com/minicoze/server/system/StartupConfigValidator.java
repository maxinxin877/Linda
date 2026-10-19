package com.minicoze.server.system;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import com.minicoze.server.config.InternalTokenProperties;

/**
 * 启动后的配置体检。
 *
 * <p><b>为什么是 {@code ApplicationReadyEvent} 而不是 {@code @PostConstruct}</b>：
 * 需要在 {@code JwtTokenProvider} 之后、且确保 Spring 上下文已完全刷新，
 * 这样失败时应用是「启动后立即退出」而不是在装配中途抛难以定位的异常。
 *
 * <p><b>与 {@code JwtTokenProvider} 的差异</b>：开发默认密钥只 warn（本地能跑），
 * 而内部令牌缺失直接 fail —— 因为内部接口<b>没有第二条认证路径</b>，
 * 开发模式下必须显式设置环境变量才能跑通，这个摩擦是<b>有意保留</b>的安全成本。
 */
@Component
public class StartupConfigValidator {

    private final InternalTokenProperties internalTokenProperties;
    private final Environment environment;

    public StartupConfigValidator(InternalTokenProperties internalTokenProperties,
                                  Environment environment) {
        this.internalTokenProperties = internalTokenProperties;
        this.environment = environment;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        String appEnv = environment.getProperty("minicoze.app-env", "dev");
        // fail-fast：未配置直接抛，进程退出
        internalTokenProperties.validate(appEnv);
    }
}