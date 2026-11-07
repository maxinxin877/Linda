package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.storage.OssObjectReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 按 fileUrl 拉取文件字节（登记时算 hash、Job 时解析）。
 *
 * <p>🔒 信任边界：fileUrl 由前端回传、未经服务端校验。加固点：
 * <ul>
 *   <li>只允许 http/https（拒绝 file:/gopher:/jar: 等本地协议）；</li>
 *   <li>域名解析后拒绝私网 / 回环 / 链路本地地址（含 169.254.169.254 云元数据）；</li>
 *   <li>重定向自己跟，每一跳都重新校验目标地址（不交给 HttpClient 自动跟随）；</li>
 *   <li>先看 Content-Length，再按上限读 body，超大文件不整体进内存。</li>
 * </ul>
 *
 * <p>本地联调（file server 在 127.0.0.1）需要放开私网地址：
 * {@code minicoze.knowledge.file-fetch.allow-private-addresses=true}，默认关闭。
 * 长期方向仍是基础 B 提供「fileId → 内网可读地址」，RAG 不接受任意 URL。
 *
 * <p>⚠️ 临时例外：本桶（私有 OSS）的地址不走上面的匿名 HTTP 路径，而是委派给
 * {@link OssObjectReader} 用服务端凭据直读——那是基础 B 修好前的过渡，落地后删除。
 */
@Component
public class FileFetcher {

    private static final Logger log = LoggerFactory.getLogger(FileFetcher.class);
    private static final long MAX_BYTES = 20L * 1024 * 1024;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);
    private static final int MAX_REDIRECTS = 3;

    /** 允许拉取私网/回环地址：仅本地联调打开，生产必须保持 false */
    @Value("${minicoze.knowledge.file-fetch.allow-private-addresses:false}")
    private boolean allowPrivateAddresses;

    /**
     * ⚠️ 临时方案（仅知识库模块兜底）：本桶地址改走服务端凭据直读，绕开私有桶匿名 GET 的 403。
     *
     * <p>这是基础 B 尚未提供「fileId → 字节」通道前的过渡；正式修复落地后删除本字段与
     * {@link #fetch(String)} 顶部的分支。用 {@code @Autowired(required=false)} 是为了不改变
     * 本类无参构造（既有单测 {@code new FileFetcher()} 直接实例化它）。
     */
    @Autowired(required = false)
    private OssObjectReader ossObjectReader;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            // 重定向自己跟：自动跟随会在第一跳校验之后跳到未校验的地址
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public byte[] fetch(String fileUrl) {
        // ⚠️ 临时分支：本桶地址用服务端凭据直读（私有桶匿名 GET 必 403）。
        //    正式修复 = 基础 B 提供 fileId → 字节接口，见 OssObjectReader 类注释，届时删除本分支。
        if (ossObjectReader != null && ossObjectReader.isOwnBucketUrl(fileUrl)) {
            return ossObjectReader.read(fileUrl);
        }
        URI uri = parseUri(fileUrl);
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            requireReachableHost(uri);
            HttpResponse<InputStream> response = send(uri);
            int status = response.statusCode();
            if (isRedirect(status)) {
                URI next = resolveRedirect(uri, response);
                closeQuietly(response);
                uri = next;
                continue;
            }
            if (status >= 300) {
                closeQuietly(response);
                throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                        "文件拉取失败（HTTP " + status + "）");
            }
            return readBody(response);
        }
        throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "文件拉取重定向次数过多");
    }

    private URI parseUri(String fileUrl) {
        if (fileUrl == null || fileUrl.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "fileUrl 不能为空");
        }
        URI uri;
        try {
            uri = new URI(fileUrl.trim());
        } catch (URISyntaxException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "fileUrl 不是合法 URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "fileUrl 只支持 http/https");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "fileUrl 缺少主机名");
        }
        return uri;
    }

    /**
     * 拒绝私网 / 回环 / 链路本地目标。
     *
     * <p>⚠️ 这里做的是「解析后校验」：DNS 在校验与建连之间仍可能变化（rebinding）。
     * 真正的闭环要靠出口侧网络策略或基础 B 的 fileId 通道。
     */
    private void requireReachableHost(URI uri) {
        String host = uri.getHost();
        if ("localhost".equalsIgnoreCase(host)) {
            if (!allowPrivateAddresses) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "fileUrl 不允许指向本机地址");
            }
            return;
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (IOException e) {
            log.warn("[knowledge] 文件域名解析失败 host={} error={}", host, e.getMessage());
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "文件域名解析失败");
        }
        if (addresses.length == 0) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "fileUrl 域名解析不到地址");
        }
        if (allowPrivateAddresses) {
            return;
        }
        for (InetAddress address : addresses) {
            if (isPrivate(address)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "fileUrl 不允许指向内网地址");
            }
        }
    }

    /** 私网 / 回环 / 链路本地 / 组播判定 */
    private boolean isPrivate(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] raw = address.getAddress();
        if (address instanceof Inet4Address) {
            int first = raw[0] & 0xFF;
            int second = raw[1] & 0xFF;
            // 100.64.0.0/10：运营商级 NAT 段，同样不可达公网服务
            return first == 100 && second >= 64 && second <= 127;
        }
        if (address instanceof Inet6Address) {
            // fc00::/7 唯一本地地址
            return (raw[0] & 0xFE) == 0xFC;
        }
        return false;
    }

    private HttpResponse<InputStream> send(URI uri) {
        try {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(REQUEST_TIMEOUT)
                    .GET()
                    .build();
            return httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "fileUrl 不是合法 URL");
        } catch (IOException e) {
            log.warn("[knowledge] 文件拉取失败：{}", e.getMessage());
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "文件拉取失败或超时");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "文件拉取被中断");
        }
    }

    private boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    /** 解析重定向目标；相对路径按当前 URI 解析，绝对地址下一跳重新校验 */
    private URI resolveRedirect(URI current, HttpResponse<InputStream> response) {
        Optional<String> location = response.headers().firstValue("location");
        if (location.isEmpty() || location.get().isBlank()) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "文件拉取重定向缺少 Location");
        }
        try {
            URI next = current.resolve(new URI(location.get().trim()));
            String scheme = next.getScheme() == null ? "" : next.getScheme().toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "重定向目标只支持 http/https");
            }
            if (next.getHost() == null || next.getHost().isBlank()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "重定向目标缺少主机名");
            }
            return next;
        } catch (URISyntaxException e) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "重定向地址不合法");
        }
    }

    /** 先看 Content-Length，再按上限读 body；超限不整体进内存 */
    private byte[] readBody(HttpResponse<InputStream> response) {
        try (InputStream in = response.body()) {
            Optional<String> length = response.headers().firstValue("content-length");
            if (length.isPresent()) {
                try {
                    if (Long.parseLong(length.get().trim()) > MAX_BYTES) {
                        throw new BusinessException(ErrorCode.PARAM_INVALID,
                                "文件超过 RAG 内存上限（20MB）");
                    }
                } catch (NumberFormatException ignored) {
                    // Content-Length 不可信：交给下面的流式限额兜底
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            long total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_BYTES) {
                    throw new BusinessException(ErrorCode.PARAM_INVALID, "文件超过 RAG 内存上限（20MB）");
                }
                out.write(buffer, 0, read);
            }
            byte[] body = out.toByteArray();
            if (body.length == 0) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "文件内容为空");
            }
            return body;
        } catch (IOException e) {
            log.warn("[knowledge] 文件读取失败：{}", e.getMessage());
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "文件读取失败或超时");
        }
    }

    private void closeQuietly(HttpResponse<InputStream> response) {
        try {
            response.body().close();
        } catch (IOException | RuntimeException ignored) {
            // 关闭失败不影响主流程
        }
    }
}
