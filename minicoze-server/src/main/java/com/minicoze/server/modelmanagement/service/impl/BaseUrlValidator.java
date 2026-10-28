package com.minicoze.server.modelmanagement.service.impl;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.config.ModelProperties;

/**
 * baseUrl 安全校验：强制 https + 拒绝内网 / 回环 / 链路本地 / 组播地址。
 *
 * <p><b>为什么必须做</b>：baseUrl 由用户填写，服务端会带着解密后的 Key 去请求它。
 * 不校验就等于给了一个"用我们的 Key 打内网"的跳板（SSRF）：可探内网端口、可打元数据服务
 * （169.254.169.254）、可把 Key 送到攻击者机器上。
 *
 * <p><b>已知局限</b>：只在写入时解析域名，<b>无法防 DNS Rebinding</b>
 * （校验时解析到公网、调用时解析到内网）。彻底解法是把上游调用收进独立出口代理，
 * 本模块先覆盖最常见的误配与低级攻击，并在此记录该缺口。
 */
@Component
public class BaseUrlValidator {

    private static final Logger log = LoggerFactory.getLogger(BaseUrlValidator.class);

    private static final int MAX_LENGTH = 255;

    private final ModelProperties properties;

    public BaseUrlValidator(ModelProperties properties) {
        this.properties = properties;
    }

    /**
     * 校验，不通过直接抛 40000。
     *
     * @param rawUrl 待校验地址（可为空：为空表示"继承服务商默认地址"）
     * @param field  字段名，用于错误提示
     * @return 去掉首尾空白与末尾斜杠的规范地址；入参为空返回 {@code null}
     */
    public String validate(String rawUrl, String field) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return null;
        }
        String value = stripTrailingSlash(rawUrl.trim());
        if (value.length() > MAX_LENGTH) {
            throw invalid(field, "长度不能超过 " + MAX_LENGTH + " 字符");
        }

        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException ex) {
            throw invalid(field, "不是合法的 URL");
        }

        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        boolean allowPrivate = properties.getSecurity().isAllowPrivateBaseUrl();
        if (!"https".equals(scheme) && !(allowPrivate && "http".equals(scheme))) {
            throw invalid(field, "必须使用 https");
        }
        if (uri.getRawUserInfo() != null) {
            throw invalid(field, "不允许携带用户名 / 口令");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw invalid(field, "缺少主机名");
        }
        if (uri.getRawQuery() != null) {
            throw invalid(field, "不允许携带查询参数");
        }

        if (allowPrivate) {
            log.warn("[model] MODEL_ALLOW_PRIVATE_BASE_URL=true，已放行内网地址校验：{}", host);
            return value;
        }
        assertPublicHost(host, field);
        return value;
    }

    /** 域名解析后逐个地址检查；解析失败按非法处理 */
    private void assertPublicHost(String host, String field) {
        String lower = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(lower) || lower.endsWith(".localhost") || lower.endsWith(".local")) {
            throw invalid(field, "不允许指向本机 / 本地域");
        }
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (!isPublic(address)) {
                    throw invalid(field, "不允许指向内网 / 回环 / 链路本地地址");
                }
            }
        } catch (UnknownHostException ex) {
            throw invalid(field, "主机名无法解析");
        }
    }

    private boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return false;
        }
        byte[] raw = address.getAddress();
        if (raw.length == 4) {
            int first = raw[0] & 0xFF;
            int second = raw[1] & 0xFF;
            // 100.64.0.0/10 运营商级 NAT
            if (first == 100 && second >= 64 && second <= 127) {
                return false;
            }
            // 0.0.0.0/8
            if (first == 0) {
                return false;
            }
        } else if (raw.length == 16) {
            // IPv6 唯一本地地址 fc00::/7
            if ((raw[0] & 0xFE) == 0xFC) {
                return false;
            }
        }
        return true;
    }

    private static String stripTrailingSlash(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }

    private static BusinessException invalid(String field, String reason) {
        return new BusinessException(ErrorCode.PARAM_INVALID, field + " " + reason);
    }
}
