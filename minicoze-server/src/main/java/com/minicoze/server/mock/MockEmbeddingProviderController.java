package com.minicoze.server.mock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 模型<b>服务商</b>的 mock：OpenAI 兼容的 {@code POST /embeddings}。
 *
 * <p>🔴 <b>它不是模型管理（基础 D）的接口</b>：RAG 拿到凭据后直连的是服务商，
 * 报文格式按 OpenAI 兼容协议走，<b>不套</b> {@code Result{code,message,data}} 外壳。
 * 直连客户端解析的是 {@code data[].embedding}，套了外壳就解不出来。
 *
 * <p><pre>
 * POST /mock-model-service/provider/v1/embeddings
 *   header: Authorization: Bearer {@code MockEmbeddingCredentialProvider#MOCK_API_KEY}
 *   body:   { "model": "text-embedding-v4", "input": ["文本1", "文本2"] }
 *   → { "data": [ { "index":0, "embedding":[...] }, ... ] }
 * </pre>
 *
 * <p>错误响应也按服务商的来：HTTP 状态 + {@code {"error":{"message":...}}}。
 * 直连客户端据此把 401 翻译成「Key 无效」、5xx 翻译成「上游临时故障（可重试）」。
 *
 * <p>鉴权：Key 不对直接 401（不重试），这正是真实服务商的行为。
 *
 * <p>开关默认关（{@code minicoze.mock.model-service.enabled=false}）。
 */
@RestController
@RequestMapping("/mock-model-service/provider")
@ConditionalOnProperty(name = "minicoze.mock.model-service.enabled", havingValue = "true")
public class MockEmbeddingProviderController {

    /** 单次请求的最大条数，与真实服务商一样需要分批 */
    private static final int MAX_BATCH_SIZE = 256;

    @PostMapping("/v1/embeddings")
    public ResponseEntity<Map<String, Object>> embeddings(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestBody(required = false) Map<String, Object> body) {
        if (!isValidKey(authorization)) {
            return error(HttpStatus.UNAUTHORIZED, "invalid api key");
        }
        Map<String, Object> request = body == null ? Map.of() : body;
        Object model = request.get("model");
        if (model == null || String.valueOf(model).isBlank()) {
            return error(HttpStatus.BAD_REQUEST, "model is required");
        }
        String modelName = String.valueOf(model).trim();
        MockModelCatalog.MockModel catalogModel = MockModelCatalog.findByModelName(modelName)
                .orElse(null);
        if (catalogModel == null) {
            return error(HttpStatus.BAD_REQUEST, "model not found: " + modelName);
        }
        if (!"embedding".equalsIgnoreCase(catalogModel.modelType())) {
            return error(HttpStatus.BAD_REQUEST, "model is not an embedding model: " + modelName);
        }

        if (!(request.get("input") instanceof List<?> rawInputs) || rawInputs.isEmpty()) {
            return error(HttpStatus.BAD_REQUEST, "input is required and must not be empty");
        }
        if (rawInputs.size() > MAX_BATCH_SIZE) {
            return error(HttpStatus.BAD_REQUEST, "input too large, max " + MAX_BATCH_SIZE);
        }
        List<String> inputs = new ArrayList<>(rawInputs.size());
        for (Object item : rawInputs) {
            if (item == null) {
                return error(HttpStatus.BAD_REQUEST, "input must not contain null");
            }
            inputs.add(String.valueOf(item));
        }

        List<Map<String, Object>> data = new ArrayList<>(inputs.size());
        for (int i = 0; i < inputs.size(); i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("index", i);
            item.put("embedding", MockEmbeddingVectors.vectorOf(inputs.get(i), catalogModel.embeddingDim()));
            data.add(item);
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("data", data);
        response.put("model", catalogModel.modelName());
        return ResponseEntity.ok(response);
    }

    /** Bearer 校验：只认 mock 的假 Key */
    private boolean isValidKey(String authorization) {
        if (authorization == null) {
            return false;
        }
        String prefix = "Bearer ";
        if (!authorization.startsWith(prefix)) {
            return false;
        }
        return authorization.substring(prefix.length()).trim()
                .equals(MockEmbeddingCredentialProvider.MOCK_API_KEY);
    }

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("message", message);
        error.put("type", "invalid_request_error");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", error);
        return ResponseEntity.status(status).body(body);
    }
}
