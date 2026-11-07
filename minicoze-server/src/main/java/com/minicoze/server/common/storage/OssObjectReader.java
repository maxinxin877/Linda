package com.minicoze.server.common.storage;

import com.aliyun.oss.ClientException;
import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSException;
import com.aliyun.oss.model.OSSObject;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 用服务端凭据直读 OSS 桶的对象字节。
 *
 * <p><b>公共组件</b>：位于 {@code common.storage}，供 file（文件预览）与
 * knowledge（文档索引）两个模块共用。原先它只在 knowledge 模块内，
 * 是因为只有那条链路需要读字节；现在文件预览也要读，两个模块都依赖它 ——
 * 放在 {@code common} 下依赖方向才是对的（file 与 knowledge 都依赖底层能力）。
 *
 * <p>存在的原因：上传接口存的是「假设桶公开」的裸 URL
 * （{@code FileServiceImpl} 拼接 {@code https://{bucket}.{endpoint}/{key}}），
 * 而桶 ACL 可能是私有的，匿名 HTTP GET 会 {@code 403 AccessDenied}，
 * 导致「拉字节」这一步断链。
 *
 * <p>⚠️ <b>本类只解决「读本桶对象」，不解决「归属校验」</b>：
 * {@code fileUrl} 由前端回传、未经服务端校验。本类只接受「本桶域名 + 上传 key 形态」
 * 的地址来收窄面，但<b>无法校验该对象是否属于当前用户</b>。
 * 归属校验是<b>调用方</b>的责任 —— 调用方若需要，必须自己在读之前校验归属。
 *
 * <p>长期方案：由基础 B 提供 {@code fileId → 字节/短链} 通道，
 * 各业务侧只认 fileId、不再碰 URL。届时本类可整体删除。
 */
@Component
public class OssObjectReader {

    private static final Logger log = LoggerFactory.getLogger(OssObjectReader.class);

    private static final long MAX_BYTES = 20L * 1024 * 1024;

    /**
     * 上传对象的 key 形态（见 FileServiceImpl 的 objectName 拼接）。只放行这两种，挡住目录穿越与非上传对象。
     *
     * <p>两种格式并存是必须的：改造后新上传走 {@code type/yyyy/MM/dd/UUID.ext}，
     * 而桶里已有的历史对象仍是 {@code type/yyyyMMddHHmmss/UUID.ext}。
     * 只认新格式会让所有存量文件的预览/原文一律 500。
     */
    private static final Pattern UPLOAD_KEY = Pattern.compile(
            "^(?:[^/]+/(?:\\d{14}|\\d{4}/\\d{2}/\\d{2}))/[^/]+$");

    private final OSS ossClient;
    private final String bucket;
    /** 本桶对外主机名：{@code {bucket}.{endpoint}}，用于判断 URL 是否指向本桶 */
    private final String ossHost;

    public OssObjectReader(OSS ossClient,
                           @Value("${aliyun.oss.bucket}") String bucket,
                           @Value("${aliyun.oss.endpoint}") String endpoint) {
        this.ossClient = ossClient;
        this.bucket = bucket;
        this.ossHost = bucket + "." + stripScheme(endpoint);
    }

    /** fileUrl 是否指向「本桶」的 OSS 地址。只有本桶才用服务端凭据直读。 */
    public boolean isOwnBucketUrl(String fileUrl) {
        URI uri = parse(fileUrl);
        return uri != null
                && "https".equalsIgnoreCase(uri.getScheme())
                && ossHost.equalsIgnoreCase(uri.getHost());
    }

    /**
     * 删除对象，失败只记日志不抛。
     *
     * <p>为什么吞异常：对象可能本来就不存在（历史数据重复删、上传失败的回滚），
     * 抛出去会让用户看到「删除失败」，但其实库里该删的已经删了，
     * 状态比吞掉更让人困惑。真正需要告警的是「桶整体不可用」，交给日志采集侧。
     *
     * <p>⚠️ 非本桶地址一律不碰：{@code fileUrl} 由用户上传时回传，可能是外部 URL，
     * 拿服务端凭据去删外部地址不仅无效，还可能误删同名的本桶对象。
     */
    public void deleteQuietly(String fileUrl) {
        if (!isOwnBucketUrl(fileUrl)) {
            log.warn("[storage] 跳过一个非本桶地址的删除请求：{}", fileUrl);
            return;
        }
        String key;
        try {
            key = objectKeyOf(fileUrl);
        } catch (BusinessException e) {
            // 形态非法（<invalid-key>）说明这条记录本来就不是本系统上传的，没有对象可删
            log.warn("[storage] 跳过非上传形态的删除请求：{}", fileUrl);
            return;
        }
        try {
            ossClient.deleteObject(bucket, key);
            log.info("[storage] 已删除 OSS 对象 bucket={} key={}", bucket, key);
        } catch (OSSException e) {
            log.warn("[storage] OSS 删除失败 bucket={} key={} ec={} requestId={}",
                    bucket, key, e.getErrorCode(), e.getRequestId());
        } catch (RuntimeException e) {
            log.warn("[storage] OSS 删除异常 bucket={} key={} error={}", bucket, key, e.getMessage());
        }
    }

    /** 直读对象字节。调用方需先经 {@link #isOwnBucketUrl} 确认是本桶地址。 */
    public byte[] read(String fileUrl) {
        try (OSSObject object = open(fileUrl)) {
            try (InputStream in = object.getObjectContent()) {
                return readCapped(in, object.getObjectMetadata().getContentLength());
            }
        } catch (OSSException e) {
            // 私有桶凭据错 / 对象不存在 / 桶配置错都会走这里，日志带 ec 便于与 OSS 侧对齐
            log.error("[storage] OSS 读对象失败 bucket={} key={} ec={} requestId={}",
                    bucket, objectKeyOf(fileUrl), e.getErrorCode(), e.getRequestId(), e);
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "文件存储读取失败（OSS " + e.getErrorCode() + "）");
        } catch (ClientException e) {
            log.error("[storage] OSS 客户端异常 bucket={} key={} error={}",
                    bucket, objectKeyOf(fileUrl), e.getMessage(), e);
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "文件存储读取失败（OSS 连接异常）");
        } catch (IOException e) {
            log.error("[storage] OSS 读流失败 bucket={} key={} error={}",
                    bucket, objectKeyOf(fileUrl), e.getMessage(), e);
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "文件读取失败或超时");
        }
    }

    /**
     * 流式打开对象，调用方负责关闭。
     *
     * <p>用于「原样透传字节」的场景（如文件内联预览）：直接把 OSS 的流接到 HTTP 响应，
     * 不在内存里落一整份 —— 大 PDF（十几 MB）不会把堆吃满。
     *
     * <p>⚠️ 调用方必须保证：读取过程中<b>不再</b>关闭流，否则与 try-with-resources 冲突。
     */
    public OSSObject open(String fileUrl) {
        URI uri = parse(fileUrl);
        if (uri == null || !ossHost.equalsIgnoreCase(uri.getHost())) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "文件存储读取失败（非本桶地址）");
        }
        String objectKey = objectKey(uri.getPath());
        try {
            return ossClient.getObject(bucket, objectKey);
        } catch (OSSException e) {
            log.error("[storage] OSS 打开对象失败 bucket={} key={} ec={} requestId={}",
                    bucket, objectKey, e.getErrorCode(), e.getRequestId(), e);
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "文件存储读取失败（OSS " + e.getErrorCode() + "）");
        } catch (ClientException e) {
            log.error("[storage] OSS 客户端异常 bucket={} key={} error={}",
                    bucket, objectKey, e.getMessage(), e);
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "文件存储读取失败（OSS 连接异常）");
        }
    }

    /** 从 URL 反解 objectKey（仅用于日志；URL 非法时返回占位串，不抛异常） */
    private String objectKeyOf(String fileUrl) {
        URI uri = parse(fileUrl);
        if (uri == null) {
            return "<invalid-url>";
        }
        try {
            return objectKey(uri.getPath());
        } catch (BusinessException e) {
            return "<invalid-key>";
        }
    }

    /** 从 URL path 反解 objectKey；非法形态一律拒绝并留日志，不静默吞掉。 */
    private String objectKey(String path) {
        String key = path == null ? "" : path;
        while (key.startsWith("/")) {
            key = key.substring(1);
        }
        if (key.isBlank()) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "文件存储读取失败（对象 key 为空）");
        }
        if (key.contains("..") || !UPLOAD_KEY.matcher(key).matches()) {
            // 反解失败即视为脏数据/越权尝试：打日志是为了排障时能看到到底传了什么
            log.warn("[knowledge] 拒绝非上传形态的 OSS objectKey：{}", key);
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "文件存储读取失败（对象 key 非法）");
        }
        return key;
    }

    /** 按上限读 body；先信 Content-Length，再用流式总量兜底。上限与 FileFetcher 对齐（20MB）。 */
    private byte[] readCapped(InputStream in, long declaredLength) throws IOException {
        if (declaredLength > MAX_BYTES) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "文件超过 RAG 内存上限（20MB）");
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
    }

    private static URI parse(String fileUrl) {
        if (fileUrl == null || fileUrl.isBlank()) {
            return null;
        }
        try {
            return new URI(fileUrl.trim());
        } catch (URISyntaxException e) {
            return null;
        }
    }

    /** endpoint 可能带 scheme（{@code https://oss-...}）也可能不带，统一剥成裸主机名 */
    private static String stripScheme(String endpoint) {
        String host = endpoint == null ? "" : endpoint.trim();
        if (host.regionMatches(true, 0, "https://", 0, 8)) {
            host = host.substring(8);
        } else if (host.regionMatches(true, 0, "http://", 0, 7)) {
            host = host.substring(7);
        }
        while (host.endsWith("/")) {
            host = host.substring(0, host.length() - 1);
        }
        return host;
    }
}
