package com.minicoze.server.workflow.support;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;

/**
 * HTTP 节点地址守卫：强制 https + 拒绝内网 / 回环 / 链路本地 / 组播地址。
 *
 * <p>为什么必须做：HTTP 节点的地址由使用者在画布上填写，引擎会带着服务端网络身份去请求它。
 * 不校验就等于给了一个"探内网端口、打云厂商元数据服务"的跳板（SSRF）。
 *
 * <p>为什么不复用模型管理的 BaseUrlValidator：
 * 两者规则相近但语义不同 —— baseUrl 有"允许内网"的总开关（本机 Ollama 场景）且不允许带查询串，
 * 而 HTTP 节点必须允许查询串、且绝不能给画布作者放开内网。
 * 跨模块 import 还会把两个模块的发布节奏绑在一起，所以这里刻意复制规则而不是共用。
 *
 * <p>做成静态工具而不是 Spring Bean：保存时的画布校验在 WorkflowServiceImpl 里，
 * 那里已经有 7 个构造参数，为一个无状态工具再加一个会连带改动 4 个测试类；
 * 执行器侧的测试替换点用 protected 方法留出，不需要注入。
 *
 * <p>两道校验的分工：
 * <ul>
 *   <li>{@code validateForSave}：保存画布时跑，只做不联网的判断（协议、主机名形态、字面量 IP），
 *       因为保存时解析 DNS 会拖慢保存、也会因为离线环境无故拒绝合法配置；</li>
 *   <li>{@code resolve}：真正发请求前跑，包含域名解析后的逐地址检查，
 *       覆盖"保存时域名还没解析、或解析结果变了"的情况。</li>
 * </ul>
 *
 * <p>已知局限：DNS 解析与真正建连之间仍有时间窗（DNS Rebinding），
 * 彻底解法是把外呼收进独立出口代理；本模块先覆盖误配与低级攻击，此缺口记在这里。
 */
public final class UrlGuard {

    private static final Logger log = LoggerFactory.getLogger(UrlGuard.class);

    private static final int MAX_LENGTH = 2048;

    private UrlGuard() {
    }

    /**
     * 保存时校验：不解析 DNS。
     *
     * @param rawUrl 节点里填的地址
     * @param field  错误提示里的字段名（如 "url"）
     */
    public static void validateForSave(String rawUrl, String field) {
        URI uri = parse(rawUrl, field);
        assertHostShape(uri.getHost(), field);
    }

    /**
     * 发请求前校验：解析 DNS 并逐个检查地址。
     *
     * @return 规范化的 URI，供调用方直接建请求
     */
    public static URI resolve(String rawUrl, String field) {
        URI uri = parse(rawUrl, field);
        String host = uri.getHost();
        assertHostShape(host, field);
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (!isPublic(address)) {
                    throw invalid(field, "不允许指向内网 / 回环 / 链路本地地址");
                }
            }
        } catch (UnknownHostException ex) {
            throw invalid(field, "主机名无法解析");
        }
        log.debug("[workflow] http 节点地址校验通过 host={}", host.toLowerCase(Locale.ROOT));
        return uri;
    }

    private static URI parse(String rawUrl, String field) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw invalid(field, "不能为空");
        }
        String value = rawUrl.trim();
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
        if (!"https".equals(scheme)) {
            throw invalid(field, "必须使用 https（http 明文会让请求体和凭据在链路上裸奔）");
        }
        if (uri.getRawUserInfo() != null) {
            throw invalid(field, "不允许在地址里携带用户名 / 口令，请改用请求头");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw invalid(field, "缺少主机名");
        }
        return uri;
    }

    /**
     * 主机名形态检查，不联网。
     *
     * <p>字面量 IP 直接判内网，域名只做后缀黑名单 + 交给运行时解析；
     * 这样保存时不会因为一个暂时解析不到的域名而拒绝保存。
     */
    private static void assertHostShape(String host, String field) {
        String lower = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(lower) || lower.endsWith(".localhost") || lower.endsWith(".local")) {
            throw invalid(field, "不允许指向本机 / 本地域");
        }
        if (isIpLiteral(lower) && !isPublicIpLiteral(lower)) {
            throw invalid(field, "不允许指向内网 / 回环 / 链路本地地址");
        }
    }

    private static boolean isIpLiteral(String host) {
        if (host.startsWith("[") || host.contains(":")) {
            return true;
        }
        return host.matches("\\d{1,3}(\\.\\d{1,3}){3}");
    }

    private static boolean isPublicIpLiteral(String host) {
        try {
            return isPublic(InetAddress.getByName(host));
        } catch (UnknownHostException ex) {
            return false;
        }
    }

    private static boolean isPublic(InetAddress address) {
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
            // 0.0.0.0/8
            if (first == 0) {
                return false;
            }
            // 100.64.0.0/10 运营商级 NAT
            if (first == 100 && second >= 64 && second <= 127) {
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

    private static BusinessException invalid(String field, String reason) {
        return new BusinessException(ErrorCode.PARAM_INVALID, field + " " + reason);
    }
}
