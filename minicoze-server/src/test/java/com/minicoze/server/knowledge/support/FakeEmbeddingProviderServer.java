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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 模型<b>服务商</b>的替身：OpenAI 兼容的 {@code POST /embeddings}。
 *
 * <p>RAG 改成直连服务商后，测试里需要两个不同的上游替身：
 * <ul>
 *   <li>{@link FakeModelServer} —— 模型管理：只出模型元数据（列表）</li>
 *   <li>本类 —— 服务商：出向量，报文是 OpenAI 兼容格式（{@code data[].embedding}，
 *       <b>不套</b> {@code Result{code,message,data}} 外壳）</li>
 * </ul>
 *
 * <p>可触发的失败：
 * <ul>
 *   <li>{@link Mode#HTTP_500} —— 上游临时故障（可重试，RAG 会退避重试 3 次）</li>
 *   <li>{@link Mode#HTTP_401} —— Key 无效（不可重试）</li>
 *   <li>{@link Mode#WRONG_DIM_1536} —— 返回维度与知识库冻结维度不符（→ 44003）</li>
 * </ul>
 * 另外支持按<b>文本标记</b>触发（{@link #failMarker} / {@link #wrongDimMarker}），
 * 供「只有含标记的那条文本才失败」的场景使用。
 */
public final class FakeEmbeddingProviderServer {

    public enum Mode {
        /** 正常：按模型维度返回向量 */
        OK,
        /** 返回 1536 维向量（与 1024 维知识库不符）→ 44003 */
        WRONG_DIM_1536,
        /** 上游 5xx：可重试 */
        HTTP_500,
        /** Key 无效：不可重试 */
        HTTP_401
    }

    /** 文本 → 向量 */
    public interface VectorFn {
        float[] vector(String text, int dim);
    }

    /** 模型名 → 维度 */
    public interface DimFn {
        int dim(String modelName);
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpServer server;
    private final VectorFn vectorFn;
    private final DimFn dimFn;
    private final AtomicReference<Mode> mode = new AtomicReference<>(Mode.OK);
    private final AtomicReference<String> failMarker = new AtomicReference<>(null);
    private final AtomicReference<String> wrongDimMarker = new AtomicReference<>(null);
    private final AtomicInteger calls = new AtomicInteger();
    /** 最近一次请求体（用来断言客户端确实显式传了 dimensions） */
    private final AtomicReference<JsonNode> lastBody = new AtomicReference<>(null);

    public FakeEmbeddingProviderServer(VectorFn vectorFn, DimFn dimFn) {
        this.vectorFn = vectorFn;
        this.dimFn = dimFn;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/embeddings", this::handle);
            server.start();
        } catch (IOException e) {
            throw new IllegalStateException("fake embedding provider failed to start", e);
        }
    }

    /** 服务商根地址；RAG 会在其后拼 {@code /embeddings} */
    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void mode(Mode newMode) {
        mode.set(newMode);
    }

    /** 含该标记的文本 → HTTP 500（可重试） */
    public void failMarker(String marker) {
        failMarker.set(marker);
    }

    /** 含该标记的文本 → 返回 1536 维向量（→ 44003） */
    public void wrongDimMarker(String marker) {
        wrongDimMarker.set(marker);
    }

    public int calls() {
        return calls.get();
    }

    /**
     * 最近一次请求体。
     *
     * <p>用来断言客户端真的显式传了 {@code dimensions} —— 这是本替身与真实服务商的
     * 一处关键一致：OpenAI 兼容接口在<b>不传</b> dimensions 时会用服务商的默认维度，
     * 而默认维度会随模型版本漂移。所以替身也必须「传了就用传的」。
     */
    public JsonNode lastBody() {
        return lastBody.get();
    }

    /** 最近一次请求里显式带的 dimensions；没传返回 null */
    public Integer lastRequestedDim() {
        JsonNode body = lastBody.get();
        if (body == null) {
            return null;
        }
        JsonNode dim = body.path("dimensions");
        return dim.isInt() ? dim.asInt() : null;
    }

    public void stop() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        calls.incrementAndGet();
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        if (auth == null || !auth.startsWith("Bearer ")) {
            write(exchange, 401, errorBody("missing bearer token"));
            return;
        }
        JsonNode root;
        try (InputStream in = exchange.getRequestBody()) {
            root = JSON.readTree(in.readAllBytes());
        } catch (Exception e) {
            write(exchange, 400, errorBody("bad request body"));
            return;
        }
        JsonNode input = root.path("input");
        if (!input.isArray() || input.isEmpty()) {
            write(exchange, 400, errorBody("input is required"));
            return;
        }
        List<String> texts = new ArrayList<>(input.size());
        for (JsonNode item : input) {
            texts.add(item.asText());
        }
        String modelName = root.path("model").asText("");

        lastBody.set(root);

        Mode current = mode.get();
        if (current == Mode.HTTP_500) {
            write(exchange, 500, errorBody("internal error"));
            return;
        }
        if (current == Mode.HTTP_401) {
            write(exchange, 401, errorBody("invalid api key"));
            return;
        }

        int dim = current == Mode.WRONG_DIM_1536 ? 1536 : dimFn.dim(modelName);
        // 🔴 与真实 OpenAI 兼容接口一致：显式传了 dimensions 就用它，没传才用模型默认维度。
        //    直接Embedder 必须显式传 —— 否则上游默认维度与库维度错位，入库会被 44003 拦下。
        JsonNode requestedDim = root.path("dimensions");
        if (current != Mode.WRONG_DIM_1536 && requestedDim.isInt()) {
            dim = requestedDim.asInt();
        }
        String wrongMarker = wrongDimMarker.get();
        if (wrongMarker != null && texts.stream().anyMatch(t -> t.contains(wrongMarker))) {
            dim = 1536;
        }
        String failText = failMarker.get();
        if (failText != null && texts.stream().anyMatch(t -> t.contains(failText))) {
            write(exchange, 500, errorBody("internal error"));
            return;
        }

        ArrayNode data = JSON.createArrayNode();
        for (int i = 0; i < texts.size(); i++) {
            ObjectNode item = data.addObject();
            item.put("index", i);
            ArrayNode vector = item.putArray("embedding");
            for (float value : vectorFn.vector(texts.get(i), dim)) {
                vector.add(value);
            }
        }
        ObjectNode response = JSON.createObjectNode();
        response.set("data", data);
        response.put("model", modelName);
        write(exchange, 200, response);
    }

    private ObjectNode errorBody(String message) {
        ObjectNode root = JSON.createObjectNode();
        ObjectNode error = root.putObject("error");
        error.put("message", message);
        error.put("type", "invalid_request_error");
        return root;
    }

    private void write(HttpExchange exchange, int status, JsonNode body) throws IOException {
        byte[] bytes = JSON.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
        exchange.close();
    }

    /** 模型名 → 维度的简单映射（未知模型按 1024） */
    public static DimFn dimOf(Map<String, Integer> dimByModel) {
        return modelName -> dimByModel.getOrDefault(modelName, 1024);
    }
}
