package com.minicoze.server.knowledge.parser.pdf;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.config.InternalTokenProperties;
import com.minicoze.server.knowledge.parser.DocBlock;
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
 * MinerU 客户端 HTTP 实现：{@code POST {base-url}/internal/parse/pdf-mineru}。
 *
 * <p>契约（与 {@code minicoze-ai/app/parsing/router.py} 对齐）：
 * <pre>
 * request : {"pdfBase64": "...", "tier": "standard"}
 * response: {"pages": 14, "blocks":[{"type":"heading","text":"...","level":1,"page":1}],
 *            "warnings": []}
 * </pre>
 *
 * <p>为什么不把 PDF 交给 Python 自己读 OSS：凭据留在 Java，Python 只收字节、不落盘。
 */
@Component
public class HttpMineruClient implements MineruClient {

    private static final Logger log = LoggerFactory.getLogger(HttpMineruClient.class);

    private static final String SERVICE_TOKEN_HEADER = "X-Service-Token";

    private final PdfParseProperties properties;
    private final InternalTokenProperties tokenProperties;
    private final RestClient client;

    public HttpMineruClient(PdfParseProperties properties, InternalTokenProperties tokenProperties) {
        this.properties = properties;
        this.tokenProperties = tokenProperties;
        PdfParseProperties.Mineru mineru = properties.getMineru();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(mineru.getConnectTimeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(mineru.getReadTimeoutMs()));
        this.client = RestClient.builder()
                .baseUrl(mineru.getBaseUrl())
                .requestFactory(factory)
                .build();
    }

    @Override
    public boolean available() {
        PdfParseProperties.Mineru mineru = properties.getMineru();
        return mineru.isEnabled() && mineru.getBaseUrl() != null && !mineru.getBaseUrl().isBlank();
    }

    @Override
    public MineruResult parse(byte[] pdfBytes) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pdfBase64", Base64.getEncoder().encodeToString(pdfBytes));
        body.put("tier", properties.getMineru().getTier());

        JsonNode root;
        try {
            root = client.post()
                    .uri(properties.getMineru().getPath())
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
            log.warn("[knowledge] MinerU 调用失败：{}", e.getMessage());
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "MinerU 解析服务不可用：" + e.getMessage());
        }
        if (root == null) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "MinerU 解析服务返回为空");
        }

        int pages = root.path("pages").asInt(0);
        List<DocBlock> blocks = new ArrayList<>();
        for (JsonNode node : root.path("blocks")) {
            String text = node.path("text").asText("");
            if (text.isBlank()) {
                continue;
            }
            int level = node.path("level").asInt(0);
            int pageNo = node.path("page").asInt(0);
            Integer page = pageNo > 0 ? pageNo : null;
            String type = node.path("type").asText("paragraph");
            switch (type) {
                case "heading" -> blocks.add(DocBlock.heading(text, clampLevel(level), page));
                case "table" -> blocks.add(DocBlock.table(text, page));
                case "code" -> blocks.add(DocBlock.code(text, page));
                default -> blocks.add(DocBlock.paragraph(text, page));
            }
        }
        List<String> warnings = new ArrayList<>();
        for (JsonNode warning : root.path("warnings")) {
            warnings.add(warning.asText(""));
        }
        return new MineruResult(pages, blocks, warnings);
    }

    private static int clampLevel(int level) {
        if (level <= 0) {
            return 1;
        }
        return Math.min(level, 6);
    }
}