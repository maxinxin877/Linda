package com.minicoze.server.workflow.service.engine.impl;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.service.engine.NodeExecutor;
import com.minicoze.server.workflow.service.engine.TransientNodeFailureException;
import com.minicoze.server.workflow.support.UrlGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * HTTP 请求节点：用节点配置的地址发一次请求，把结果交给下游。
 *
 * <p>data 契约（已与前端冻结，改这里必须同步改文档）：
 * url / method / headers / body / timeoutMs / allowNon2xx。
 *
 * <p>几条刻意的取舍：
 * <ul>
 *   <li><b>不跟随重定向</b>：跟随会让"校验过是公网地址"这个结论失效 ——
 *       公网地址 302 到 169.254.169.254 就绕过了 SSRF 校验；</li>
 *   <li><b>响应体超过 1MB 就截断</b>：整段落库会把 workflow_run_node 撑爆，
 *       而下游真正用到的往往只有前几 KB；截断标记写进输出，避免误以为拿全了；</li>
 *   <li><b>非 2xx 默认算失败</b>：大多数场景 4xx/5xx 就是配置或对方服务出了问题，
 *       静默放过会让下游拿着错误页面继续跑；确实要自己判状态码的节点开 allowNon2xx；</li>
 *   <li><b>GET / DELETE 忽略 body</b>：带上会让部分网关直接 400，
 *       契约里已写明，这里按契约丢掉而不是替使用者猜。</li>
 * </ul>
 *
 * <p>尚未实现：单次运行内最多 10 次 HTTP 调用的上限。它需要运行级计数器，
 * 而当前 NodeExecutor 接口不带运行上下文，等循环节点引入运行级状态时一起做。
 */
@Component
public class HttpNodeExecutor implements NodeExecutor {

    private static final Logger log = LoggerFactory.getLogger(HttpNodeExecutor.class);

    /** 响应体落库上限，超出部分丢弃并标记 truncated。 */
    private static final int MAX_BODY_BYTES = 1024 * 1024;

    private static final int DEFAULT_TIMEOUT_MS = 20000;

    private static final int MIN_TIMEOUT_MS = 1000;

    private static final int MAX_TIMEOUT_MS = 30000;

    /** 这些头由客户端生成，使用者填了会与真实请求冲突。 */
    private static final Set<String> RESERVED_HEADERS = Set.of("host", "content-length", "connection", "transfer-encoding");

    private static final Set<String> ALLOWED_METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE");

    private final ObjectMapper objectMapper;

    public HttpNodeExecutor(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String getType() {
        return "http";
    }

    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
        JsonNode data = node.getData();
        String rawUrl = text(data, "url");
        if (rawUrl == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "HTTP 节点缺少请求地址（url）");
        }
        // 运行时再校验一次：保存时没解析 DNS，域名指向可能在两次之间变化
        URI uri = resolveUri(rawUrl);

        String method = method(data);
        int timeoutMs = timeout(data);
        boolean allowNon2xx = bool(data, "allowNon2xx");
        Map<String, String> headers = headers(data);
        String body = body(data, method);

        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(timeoutMs))
                .method(method, body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        headers.forEach(builder::header);
        if (body != null && headers.keySet().stream().noneMatch(k -> k.equalsIgnoreCase("content-type"))) {
            // 没有显式声明类型时按 JSON 发：绝大多数下游要的是 JSON，
            // 而 ofString 的默认类型是 text/plain，很多网关会直接拒
            builder.header("Content-Type", "application/json; charset=utf-8");
        }
        HttpRequest request = builder.build();

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.min(timeoutMs, MIN_TIMEOUT_MS * 5)))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();

        long startTime = System.currentTimeMillis();
        HttpResponse<InputStream> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (HttpTimeoutException ex) {
            // 含 HttpConnectTimeoutException：连不上与读超时对使用者是同一件事
            // 标成瞬时故障：节点配了 maxRetries 时引擎会重试。注意超时不代表对方没收到，
            // 非幂等请求（POST）重试可能重复下单 —— 所以重试必须由节点显式开启，默认 0
            throw new TransientNodeFailureException(ErrorCode.PARAM_INVALID, "请求超时（" + timeoutMs + "ms）");
        } catch (IOException ex) {
            // 只覆盖「还没拿到响应」的传输层失败；已经拿到响应后读 body 失败不算，
            // 重发请求的副作用比读失败本身更糟
            throw new TransientNodeFailureException(ErrorCode.PARAM_INVALID, "HTTP 请求失败：" + messageOf(ex));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.PARAM_INVALID, "HTTP 请求被中断");
        }

        boolean truncated = false;
        String responseBody;
        try (InputStream in = response.body()) {
            byte[] raw = readLimited(in, MAX_BODY_BYTES);
            truncated = raw.length > MAX_BODY_BYTES;
            if (truncated) {
                responseBody = new String(raw, 0, MAX_BODY_BYTES, StandardCharsets.UTF_8);
            } else {
                responseBody = new String(raw, StandardCharsets.UTF_8);
            }
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "读取响应内容失败：" + messageOf(ex));
        }

        int status = response.statusCode();
        boolean success = status >= 200 && status < 300;
        log.info("[workflow] http 节点完成 method={} status={} truncated={} traceId={}",
                method, status, truncated, traceId);

        if (!success && !allowNon2xx) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "HTTP 请求失败：status=" + status + "，响应前 200 字符：" + preview(responseBody));
        }

        Map<String, Object> output = new LinkedHashMap<>();
        output.put("status", status);
        output.put("success", success);
        output.put("body", responseBody);
        output.put("durationMs", (int) (System.currentTimeMillis() - startTime));
        output.put("truncated", truncated);
        try {
            return objectMapper.writeValueAsString(output);
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "HTTP 节点结果序列化失败：" + messageOf(ex));
        }
    }

    /**
     * 最多读 {@code limit + 1} 字节：多出来的那一个字节就是"还有更多"的信号，
     * 不用把整个响应读进内存再判断。
     */
    private static byte[] readLimited(InputStream in, int limit) throws IOException {
        int cap = limit + 1;
        byte[] buffer = new byte[Math.min(cap, 8192)];
        int total = 0;
        while (total < cap) {
            int read = in.read(buffer, total, Math.min(cap - total, buffer.length - total));
            if (read < 0) {
                break;
            }
            total += read;
            if (total == buffer.length && buffer.length < cap) {
                byte[] larger = new byte[Math.min(cap, buffer.length * 2)];
                System.arraycopy(buffer, 0, larger, 0, total);
                buffer = larger;
            }
        }
        byte[] result = new byte[total];
        System.arraycopy(buffer, 0, result, 0, total);
        return result;
    }

    private static String preview(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        return trimmed.length() <= 200 ? trimmed : trimmed.substring(0, 200) + "…";
    }

    private static String messageOf(Throwable ex) {
        String msg = ex.getMessage();
        return msg == null || msg.isBlank() ? ex.getClass().getSimpleName() : msg;
    }

    private static String text(JsonNode data, String field) {
        if (data == null || !data.hasNonNull(field)) {
            return null;
        }
        String value = data.get(field).asText();
        return value.isBlank() ? null : value;
    }

    private static String method(JsonNode data) {
        String method = text(data, "method");
        if (method == null) {
            return "GET";
        }
        String upper = method.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_METHODS.contains(upper)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "HTTP 节点 method 不支持：" + method + "，可选 GET / POST / PUT / PATCH / DELETE");
        }
        return upper;
    }

    private int timeout(JsonNode data) {
        if (data == null || !data.hasNonNull("timeoutMs")) {
            return DEFAULT_TIMEOUT_MS;
        }
        JsonNode node = data.get("timeoutMs");
        int value = node.isNumber() ? node.asInt() : parseInt(node.asText(), DEFAULT_TIMEOUT_MS);
        if (value <= 0) {
            return DEFAULT_TIMEOUT_MS;
        }
        // 夹到区间内而不是报错：前端滑块可能给出越界值，为这个拒绝整次运行不划算
        return Math.max(MIN_TIMEOUT_MS, Math.min(MAX_TIMEOUT_MS, value));
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static boolean bool(JsonNode data, String field) {
        if (data == null || !data.hasNonNull(field)) {
            return false;
        }
        JsonNode node = data.get(field);
        return node.isBoolean() ? node.asBoolean() : "true".equalsIgnoreCase(node.asText());
    }

    /**
     * headers 契约是 KV 数组：{@code [{"name":"X-A","value":"1"}]}。
     * 也接受对象形态 {@code {"X-A":"1"}}，因为手写画布 JSON 时更省事。
     */
    private static Map<String, String> headers(JsonNode data) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (data == null || !data.hasNonNull("headers")) {
            return headers;
        }
        JsonNode node = data.get("headers");
        if (node.isArray()) {
            for (JsonNode item : node) {
                String name = item.hasNonNull("name") ? item.get("name").asText().trim() : null;
                if (name == null || name.isEmpty() || RESERVED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                String value = item.hasNonNull("value") ? item.get("value").asText() : "";
                headers.put(name, value);
            }
        } else if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> it = node.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> entry = it.next();
                String name = entry.getKey().trim();
                if (name.isEmpty() || RESERVED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                headers.put(name, entry.getValue().asText());
            }
        }
        return headers;
    }

    private static String body(JsonNode data, String method) {
        if ("GET".equals(method) || "DELETE".equals(method)) {
            return null;
        }
        String body = text(data, "body");
        if (body == null) {
            return null;
        }
        // 允许 body 是 JSON 对象（手写画布时更自然），统一序列化成字符串发出
        if (data.get("body").isContainerNode()) {
            return data.get("body").toString();
        }
        return body;
    }

    /**
     * 地址校验的测试替换点。
     *
     * <p>单测要请求本地 http 服务（https 需要证书，跑测试不现实），
     * 这里留一个 protected 方法让测试覆盖，生产路径始终走 UrlGuard。
     */
    protected URI resolveUri(String rawUrl) {
        return UrlGuard.resolve(rawUrl, "HTTP 节点 url");
    }

    /** 仅用于单测构造一个只带 data 的节点，避免测试里重复写 setter。 */
    static CanvasGraphDTO.Node nodeWith(ObjectNode data) {
        CanvasGraphDTO.Node node = new CanvasGraphDTO.Node();
        node.setId("http_1");
        node.setType("http");
        node.setData(data);
        return node;
    }
}
