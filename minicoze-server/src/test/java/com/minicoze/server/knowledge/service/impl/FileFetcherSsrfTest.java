package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.minicoze.server.common.exception.BusinessException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 文件拉取的 SSRF 加固。
 *
 * <p>🔴 fileUrl 来自前端回传：不拦私网地址就等于让任何人都能借服务端去读
 * 169.254.169.254（云元数据）、内网数据库和本机管理端口。
 */
@DisplayName("文件拉取的 SSRF 防护")
class FileFetcherSsrfTest {

    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private FileFetcher fetcher(boolean allowPrivate) {
        FileFetcher fetcher = new FileFetcher();
        ReflectionTestUtils.setField(fetcher, "allowPrivateAddresses", allowPrivate);
        return fetcher;
    }

    @Test
    @DisplayName("默认拒绝指向回环地址的 fileUrl")
    void loopbackIsRejected() {
        assertThatThrownBy(() -> fetcher(false).fetch(baseUrl + "/file.txt"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("内网");
    }

    @Test
    @DisplayName("默认拒绝 localhost 字面量")
    void localhostIsRejected() {
        assertThatThrownBy(() -> fetcher(false).fetch("http://localhost:8080/file.txt"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("本机");
    }

    @Test
    @DisplayName("只允许 http/https，file: 等本地协议被拒")
    void nonHttpSchemeRejected() {
        assertThatThrownBy(() -> fetcher(true).fetch("file:///etc/passwd"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("http/https");
    }

    @Test
    @DisplayName("放开私网后可以正常拉取（本地联调场景）")
    void privateAllowedWhenConfigured() {
        server.createContext("/file.txt", exchange -> respond(exchange, "hello".getBytes(StandardCharsets.UTF_8)));

        byte[] body = fetcher(true).fetch(baseUrl + "/file.txt");

        assertThat(new String(body, StandardCharsets.UTF_8)).isEqualTo("hello");
    }

    @Test
    @DisplayName("重定向到非 http 协议被拒")
    void redirectToNonHttpRejected() {
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().set("Location", "file:///etc/passwd");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });

        assertThatThrownBy(() -> fetcher(true).fetch(baseUrl + "/redirect"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("http/https");
    }

    @Test
    @DisplayName("超过 20MB 的文件被拒（边读边限额，不整体进内存）")
    void oversizedFileRejected() {
        server.createContext("/big.bin", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                byte[] block = new byte[64 * 1024];
                for (int i = 0; i < 21L * 1024 * 1024 / block.length; i++) {
                    out.write(block);
                }
            }
            exchange.close();
        });

        assertThatThrownBy(() -> fetcher(true).fetch(baseUrl + "/big.bin"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("20MB");
    }

    private void respond(HttpExchange exchange, byte[] body) throws IOException {
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
        exchange.close();
    }
}
