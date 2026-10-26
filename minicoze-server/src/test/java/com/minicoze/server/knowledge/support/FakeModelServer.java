package com.minicoze.server.knowledge.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 模型管理（基础 D）列表接口的最小替身：{@code GET /api/models}（分页）。
 *
 * <p>让 EmbeddingDirectCallAcceptanceTest 驱动<b>真实的</b> ModelCatalogClientImpl
 * 走真实 HTTP，覆盖建库校验归类与翻页拉全，不依赖模型管理模块。
 *
 * <p>🔴 <b>向量化不在这里</b>：RAG 改成直连模型服务商后，向量由
 * {@link FakeEmbeddingProviderServer} 出（OpenAI 兼容协议），两个上游各归各家。
 */
public final class FakeModelServer {

    public static final long ACTIVE_MODEL_ID = 7001L;
    public static final long DISABLED_MODEL_ID = 7002L;
    public static final long DIM_1536_MODEL_ID = 7003L;
    public static final long CHAT_MODEL_ID = 7004L;

    private final ObjectMapper json = new ObjectMapper();
    private final HttpServer server;
    private final int port;
    private final AtomicBoolean listFails = new AtomicBoolean(false);
    private final AtomicInteger listCalls = new AtomicInteger();
    /** pageSize 上限（真实接口是 100；测试里调小用来验证 RAG 确实翻页拉全） */
    private final AtomicInteger pageSizeCap = new AtomicInteger(100);

    public FakeModelServer() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/models", this::handleModels);
            server.start();
            port = server.getAddress().getPort();
        } catch (IOException e) {
            throw new IllegalStateException("fake model server failed to start", e);
        }
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + port + "/api";
    }

    public void listFails(boolean fails) {
        listFails.set(fails);
    }

    /** 调整 pageSize 上限，用来逼出「列表跨页」场景（默认与真实接口一致 = 100） */
    public void pageSizeCap(int cap) {
        pageSizeCap.set(cap);
    }

    public int listCalls() {
        return listCalls.get();
    }

    private void handleModels(HttpExchange exchange) throws IOException {
        listCalls.incrementAndGet();
        if (listFails.get()) {
            write(exchange, 503, envelope(50201, "upstream down", null));
            return;
        }
        Map<String, String> query = parseQuery(exchange.getRequestURI().getRawQuery());
        String modelType = query.get("modelType");
        boolean onlyAvailable = "true".equalsIgnoreCase(query.get("onlyAvailable"));
        int page = parseInt(query.get("page"), 1);
        int pageSize = Math.min(parseInt(query.get("pageSize"), 20), pageSizeCap.get());

        List<ObjectNode> matched = new ArrayList<>();
        for (ObjectNode model : allModels()) {
            if (modelType != null && !modelType.isBlank()
                    && !modelType.equalsIgnoreCase(model.path("modelType").asText())) {
                continue;
            }
            if (onlyAvailable && !"active".equalsIgnoreCase(model.path("status").asText())) {
                continue;
            }
            matched.add(model);
        }

        int from = Math.min((page - 1) * pageSize, matched.size());
        int to = Math.min(from + pageSize, matched.size());
        ArrayNode list = json.createArrayNode();
        matched.subList(from, to).forEach(list::add);

        ObjectNode data = json.createObjectNode();
        data.put("total", matched.size());
        data.put("page", page);
        data.put("pageSize", pageSize);
        data.set("list", list);
        write(exchange, 200, envelope(0, "ok", data));
    }

    private List<ObjectNode> allModels() {
        List<ObjectNode> models = new ArrayList<>();
        models.add(model(ACTIVE_MODEL_ID, "fake-1024", "fake-embed-1024", "active", 1024, "embedding"));
        models.add(model(DISABLED_MODEL_ID, "fake-disabled", "fake-embed-off", "disabled", 1024, "embedding"));
        models.add(model(DIM_1536_MODEL_ID, "fake-1536", "fake-embed-1536", "active", 1536, "embedding"));
        models.add(model(CHAT_MODEL_ID, "fake-chat", "fake-chat", "active", 1024, "chat"));
        return models;
    }

    private ObjectNode model(long id, String name, String modelName, String status, int dim, String type) {
        ObjectNode node = json.createObjectNode();
        node.put("id", id);
        node.put("name", name);
        node.put("modelName", modelName);
        node.put("providerCode", "fake");
        node.put("embeddingDim", dim);
        node.put("status", status);
        node.put("modelType", type);
        return node;
    }

    private ObjectNode envelope(int code, String message, JsonNode data) {
        ObjectNode root = json.createObjectNode();
        root.put("code", code);
        root.put("message", message);
        if (data == null) {
            root.putNull("data");
        } else {
            root.set("data", data);
        }
        return root;
    }

    private Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> params = new HashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return params;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            params.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                    URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return params;
    }

    private int parseInt(String raw, int fallback) {
        try {
            return raw == null ? fallback : Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private void write(HttpExchange exchange, int status, JsonNode body) throws IOException {
        byte[] bytes = json.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
        exchange.close();
    }

    public void stop() {
        server.stop(0);
    }
}
