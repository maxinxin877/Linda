package com.minicoze.server.knowledge.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Test-only file server standing in for the OSS fileUrl produced by the file module.
 * FileFetcher is exercised for real so sha256 dedupe and PDF parsing are covered.
 */
public final class TestFileServer {

    private static final Map<String, byte[]> FILES = new ConcurrentHashMap<>();
    private static final HttpServer SERVER;
    private static final int PORT;

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            SERVER.createContext("/files/", TestFileServer::handle);
            SERVER.start();
            PORT = SERVER.getAddress().getPort();
        } catch (IOException e) {
            throw new IllegalStateException("test file server failed to start", e);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> SERVER.stop(0)));
    }

    private TestFileServer() {
    }

    /** Registers file bytes and returns a URL usable as RegisterDocDTO.fileUrl. */
    public static String serve(String name, byte[] content) {
        FILES.put(name, content);
        return "http://127.0.0.1:" + PORT + "/files/" + name;
    }

    public static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        byte[] content = FILES.get(path.substring("/files/".length()));
        if (content == null) {
            exchange.sendResponseHeaders(404, 0);
            exchange.close();
            return;
        }
        exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
        exchange.sendResponseHeaders(200, content.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(content);
        }
        exchange.close();
    }
}