package com.minicoze.server.workflow.support;

import org.junit.jupiter.api.Test;

import com.minicoze.server.common.exception.BusinessException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * UrlGuard 的规则测试。
 *
 * <p>全部用字面量地址，不做真实 DNS：一是不让单测依赖网络，
 * 二是字面量 IP 正好覆盖「不联网也能拦住」的那部分规则。
 */
class UrlGuardTest {

    @Test
    void httpsPublicIpPassesSaveCheck() {
        assertDoesNotThrow(() -> UrlGuard.validateForSave("https://93.184.216.34/api/x", "url"));
    }

    @Test
    void queryStringIsAllowedBecauseHttpNodeNeedsIt() {
        // 模型管理的 baseUrl 禁查询串，HTTP 节点必须允许——这条防的是"照抄 baseUrl 规则"
        assertDoesNotThrow(() -> UrlGuard.validateForSave("https://93.184.216.34/search?q=minicoze", "url"));
    }

    @Test
    void httpSchemeIsRejected() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> UrlGuard.validateForSave("http://93.184.216.34/x", "url"));
        assertTrue(ex.getMessage().contains("必须使用 https"), ex.getMessage());
    }

    @Test
    void localhostAndLocalDomainAreRejected() {
        assertThrows(BusinessException.class, () -> UrlGuard.validateForSave("https://localhost/x", "url"));
        assertThrows(BusinessException.class, () -> UrlGuard.validateForSave("https://api.local/x", "url"));
    }

    @Test
    void privateAndLoopbackLiteralsAreRejected() {
        String[] urls = {
                "https://127.0.0.1/x",
                "https://10.0.0.8/x",
                "https://172.16.3.4/x",
                "https://192.168.1.10/x",
                "https://169.254.169.254/latest/meta-data/",
                "https://100.64.0.1/x",
        };
        for (String url : urls) {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> UrlGuard.validateForSave(url, "url"), url);
            assertTrue(ex.getMessage().contains("内网"), url + " → " + ex.getMessage());
        }
    }

    @Test
    void ipv6LoopbackIsRejected() {
        assertThrows(BusinessException.class, () -> UrlGuard.validateForSave("https://[::1]/x", "url"));
    }

    @Test
    void userInfoIsRejected() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> UrlGuard.validateForSave("https://user:pass@93.184.216.34/x", "url"));
        assertTrue(ex.getMessage().contains("用户名"), ex.getMessage());
    }

    @Test
    void malformedUrlIsRejected() {
        // URI.create 直接拒绝带空格的串 / 缺主机名的串，两者都是 40000，只是提示不同
        BusinessException ex = assertThrows(BusinessException.class, () -> UrlGuard.validateForSave("not a url", "url"));
        assertEquals("url 不是合法的 URL", ex.getMessage());
        BusinessException blank = assertThrows(BusinessException.class, () -> UrlGuard.validateForSave("   ", "url"));
        assertTrue(blank.getMessage().contains("不能为空"), blank.getMessage());
    }

    @Test
    void resolveRejectsLoopbackBeforeSendingRequest() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> UrlGuard.resolve("https://127.0.0.1:8080/x", "url"));
        assertTrue(ex.getMessage().contains("内网"), ex.getMessage());
    }
}
