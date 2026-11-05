package com.minicoze.server.modelmanagement.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.config.ModelProperties;

/**
 * baseUrl 防 SSRF（docs/13 §16.1 T4）。
 *
 * <p>刻意只用 <b>字面量 IP</b> 和 localhost：不依赖 DNS，离线也能跑。
 */
class BaseUrlValidatorTest {

    private static BaseUrlValidator validator(boolean allowPrivate) {
        ModelProperties properties = new ModelProperties();
        properties.getSecurity().setAllowPrivateBaseUrl(allowPrivate);
        return new BaseUrlValidator(properties);
    }

    private static void assertRejected(String url, boolean allowPrivate) {
        assertThatThrownBy(() -> validator(allowPrivate).validate(url, "baseUrl"))
                .as("应拒绝：%s", url)
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("非 https 一律拒绝（即使开了 allowPrivate，也只额外放行 http）")
    void shouldRejectPlainHttp() {
        assertRejected("http://8.8.8.8/v1", false);
        assertRejected("ftp://8.8.8.8/v1", false);
        assertRejected("file:///etc/passwd", false);
    }

    @Test
    @DisplayName("内网 / 回环 / 链路本地 / CGNAT 全部拒绝")
    void shouldRejectPrivateTargets() {
        assertRejected("https://localhost/v1", false);
        assertRejected("https://127.0.0.1/v1", false);
        assertRejected("https://127.0.0.1:8080/v1", false);
        assertRejected("https://10.0.0.1/v1", false);
        assertRejected("https://192.168.1.10/v1", false);
        assertRejected("https://172.16.0.1/v1", false);
        // 云元数据服务：SSRF 最经典的目标
        assertRejected("https://169.254.169.254/latest/meta-data", false);
        assertRejected("https://100.64.0.1/v1", false);
        assertRejected("https://0.0.0.0/v1", false);
        assertRejected("https://[::1]/v1", false);
        assertRejected("https://[fd00::1]/v1", false);
    }

    @Test
    @DisplayName("带用户名口令、带查询参数的地址拒绝")
    void shouldRejectUserInfoAndQuery() {
        assertRejected("https://user:pass@8.8.8.8/v1", false);
        assertRejected("https://8.8.8.8/v1?target=internal", false);
    }

    @Test
    @DisplayName("公网 https 通过，并去掉末尾斜杠")
    void shouldAcceptPublicHttps() {
        assertThat(validator(false).validate("https://8.8.8.8/v1", "baseUrl"))
                .isEqualTo("https://8.8.8.8/v1");
        assertThat(validator(false).validate("  https://8.8.8.8/v1///  ", "baseUrl"))
                .isEqualTo("https://8.8.8.8/v1");
        // 空值表示"继承服务商默认地址"
        assertThat(validator(false).validate("", "baseUrl")).isNull();
        assertThat(validator(false).validate(null, "baseUrl")).isNull();
    }

    @Test
    @DisplayName("allowPrivate=true 仅用于本地 mock：放行 http + 回环，公网行为不变")
    void shouldAllowPrivateOnlyWhenEnabled() {
        assertThat(validator(true).validate("http://127.0.0.1:11434/v1", "baseUrl"))
                .isEqualTo("http://127.0.0.1:11434/v1");
        assertRejected("http://127.0.0.1:11434/v1", false);
    }

    @Test
    @DisplayName("超长地址拒绝（列宽 VARCHAR(255)）")
    void shouldRejectTooLong() {
        String url = "https://8.8.8.8/" + "a".repeat(300);
        assertRejected(url, false);
    }
}
