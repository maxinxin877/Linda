package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 按 fileUrl 拉取文件字节（登记时算 hash、Job 时解析）。
 *
 * <p>🔒 信任边界：fileUrl 由前端回传、未经服务端校验，存在 SSRF 风险；
 * 一期接受（见 review/11 §2.6 后期事项），加固方向是基础B 提供「fileId → 内网可读地址」。
 * 这里只做 20MB 内存上限与超时保护。
 */
@Component
public class FileFetcher {

    private static final Logger log = LoggerFactory.getLogger(FileFetcher.class);
    private static final long MAX_BYTES = 20L * 1024 * 1024;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public byte[] fetch(String fileUrl) {
        if (fileUrl == null || fileUrl.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "fileUrl 不能为空");
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(fileUrl))
                    .timeout(REQUEST_TIMEOUT)
                    .GET()
                    .build();
            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() >= 300) {
                throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                        "文件拉取失败（HTTP " + response.statusCode() + "）");
            }
            byte[] body = response.body();
            if (body == null || body.length == 0) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "文件内容为空");
            }
            if (body.length > MAX_BYTES) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "文件超过 RAG 内存上限（20MB）");
            }
            return body;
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
}