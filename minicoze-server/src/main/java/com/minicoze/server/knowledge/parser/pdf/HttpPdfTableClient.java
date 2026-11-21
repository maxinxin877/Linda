package com.minicoze.server.knowledge.parser.pdf;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.config.InternalTokenProperties;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * 表格识别客户端的 HTTP 实现：{@code POST {base-url}/internal/parse/pdf-tables}。
 *
 * <p>契约（与 {@code minicoze-ai/app/parsing/router.py} 对齐）：
 * <pre>
 * request : {"pdfBase64": "...", "pages": [3,4]}
 * response: {"tables":[{"page":3,"rows":[["a","b"]]}], "warnings":["..."]}
 * </pre>
 *
 * <p>只传字节、不传 OSS 凭据：凭据留在 Java，Python 不接触文件存储，也不落盘。
 */
@Component
public class HttpPdfTableClient implements PdfTableClient {

    private static final Logger log = LoggerFactory.getLogger(HttpPdfTableClient.class);

    private static final String SERVICE_TOKEN_HEADER = "X-Service-Token";

    private final PdfParseProperties properties;
    private final InternalTokenProperties tokenProperties;
    private final RestClient client;

    public HttpPdfTableClient(PdfParseProperties properties, InternalTokenProperties tokenProperties) {
        this.properties = properties;
        this.tokenProperties = tokenProperties;
        PdfParseProperties.TableService table = properties.getTableService();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(table.getConnectTimeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(table.getReadTimeoutMs()));
        this.client = RestClient.builder()
                .baseUrl(table.getBaseUrl())
                .requestFactory(factory)
                .build();
    }

    @Override
    public boolean available() {
        PdfParseProperties.TableService table = properties.getTableService();
        return table.isEnabled() && table.getBaseUrl() != null && !table.getBaseUrl().isBlank();
    }

    @Override
    public TableExtraction extract(byte[] pdfBytes, List<Integer> pages) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pdfBase64", Base64.getEncoder().encodeToString(pdfBytes));
        body.put("pages", pages);

        JsonNode root;
        try {
            root = client.post()
                    .uri(properties.getTableService().getPath())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .headers(headers -> {
                        if (tokenProperties.isConfigured()) {
                            headers.set(SERVICE_TOKEN_HEADER, tokenProperties.getToken());
                        }
                    })
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RuntimeException e) {
            // 交给 PdfParseService 降级：表格服务挂掉不该让整篇文档入不了库
            log.warn("[knowledge] 表格识别服务调用失败：{}", e.getMessage());
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "表格识别服务不可用：" + e.getMessage());
        }

        if (root == null) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "表格识别服务返回为空");
        }
        List<TablePage> tables = new ArrayList<>();
        for (JsonNode table : root.path("tables")) {
            int page = table.path("page").asInt(0);
            List<List<String>> rows = new ArrayList<>();
            for (JsonNode row : table.path("rows")) {
                List<String> cells = new ArrayList<>();
                for (JsonNode cell : row) {
                    cells.add(cell.asText(""));
                }
                if (!cells.isEmpty()) {
                    rows.add(cells);
                }
            }
            if (page > 0 && rows.size() >= 2) {
                tables.add(new TablePage(page, rows));
            }
        }
        List<String> warnings = new ArrayList<>();
        for (JsonNode warning : root.path("warnings")) {
            warnings.add(warning.asText(""));
        }
        return new TableExtraction(tables, warnings);
    }
}