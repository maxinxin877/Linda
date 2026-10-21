package com.minicoze.server.knowledge.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Minimal fake of the model-management HTTP API (base D):
 * GET /api/model-configs[?type=embedding] and POST /api/embeddings/embed.
 *
 * <p>Lets EmbeddingDelegateAcceptanceTest drive the REAL ModelCatalogClientImpl +
 * DelegateEmbedder over real HTTP, including retries, dimension checks and
 * error-code translation, without depending on the Python/Java model module.
 */
public final class FakeModelServer {

    public enum EmbedMode {
        OK_1024,
        WRONG_DIM_1536,
        HTTP_500,
        HTTP_401,
        CODE_44009
    }

    public static final long ACTIVE_MODEL_ID = 7001L;
    public static final long DISABLED_MODEL_ID = 7002L;
    public static final long DIM_1536_MODEL_ID = 7003L;
    public static final long CHAT_MODEL_ID = 7004L;

    private final ObjectMapper json = new ObjectMapper();
    private final HttpServer server;
    private final int port;
    private final AtomicReference<EmbedMode> embedMode = new AtomicReference<>(EmbedMode.OK_1024);
    private final AtomicBoolean listFails = new AtomicBoolean(false);
    private final AtomicInteger embedCalls = new AtomicInteger();
    private final AtomicInteger listCalls = new AtomicInteger();

    public FakeModelServer() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/model-configs", this::handleModels);
            server.createContext("/api/embeddings/embed", this::handleEmbed);
            server.start();
            port = server.getAddress().getPort();
        } catch (IOException e) {
            throw new IllegalStateException("fake model server failed to start", e);
        }
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + port + "/api";
    }

    public void embedMode(EmbedMode mode) {
        embedMode.set(mode);
    }

    public void listFails(boolean fails) {
        listFails.set(fails);
    }

    public int embedCalls() {
        return embedCalls.get();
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
        String query = exchange.getRequestURI().getQuery();
        boolean onlyEmbedding = query != null && query.contains("type=embedding");
        ArrayNode data = json.createArrayNode();
        data.add(model(ACTIVE_MODEL_ID, "fake-1024", "fake-embed-1024", "active", 1024, "embedding"));
        if (!onlyEmbedding) {
            data.add(model(DISABLED_MODEL_ID, "fake-disabled", "fake-embed-off", "disabled", 1024, "embedding"));
            data.add(model(DIM_1536_MODEL_ID, "fake-1536", "fake-embed-1536", "active", 1536, "embedding"));
            data.add(model(CHAT_MODEL_ID, "fake-chat", "fake-chat", "active", 1024, "chat"));
        }
        write(exchange, 200, envelope(0, "ok", data));
    }

    private void handleEmbed(HttpExchange exchange) throws IOException {
        embedCalls.incrementAndGet();
        int inputCount = readInputCount(exchange.getRequestBody());
        switch (embedMode.get()) {
            case WRONG_DIM_1536 -> write(exchange, 200, embedPayload(inputCount, 1536));
            case HTTP_500 -> write(exchange, 500, envelope(50000, "internal error", null));
            case HTTP_401 -> write(exchange, 401, envelope(40101, "api key invalid", null));
            case CODE_44009 -> write(exchange, 200, envelope(44009, "legacy upstream code", null));
            case OK_1024 -> write(exchange, 200, embedPayload(inputCount, 1024));
            default -> write(exchange, 500, envelope(50000, "unknown mode", null));
        }
    }

    private int readInputCount(InputStream in) throws IOException {
        JsonNode root = json.readTree(in.readAllBytes());
        JsonNode inputs = root.path("inputs");
        return inputs.isArray() ? inputs.size() : 0;
    }

    private ObjectNode embedPayload(int vectorCount, int dim) {
        ArrayNode vectors = json.createArrayNode();
        int count = Math.max(vectorCount, 1);
        for (int i = 0; i < count; i++) {
            ArrayNode vector = vectors.addArray();
            vector.add(0.05);
            for (int d = 1; d < dim; d++) {
                vector.add(0.0);
            }
        }
        ObjectNode data = json.createObjectNode();
        data.set("vectors", vectors);
        data.put("dim", dim);
        data.put("modelName", dim == 1024 ? "fake-embed-1024" : "fake-embed-1536");
        return envelope(0, "ok", data);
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