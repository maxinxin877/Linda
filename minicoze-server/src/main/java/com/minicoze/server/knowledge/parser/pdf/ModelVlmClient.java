package com.minicoze.server.knowledge.parser.pdf;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.modelmanagement.service.ModelGatewayService;
import com.minicoze.server.modelmanagement.vo.ModelCredentialsVO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * 视觉模型兜底实现（Phase 3C）。
 *
 * <p>凭据来自模型管理：{@code ModelGatewayService.credentials(modelConfigId)} 返回
 * baseUrl / apiKey / modelName / protocol；本类只做「渲染页面 → 多模态请求 → 取文本」，
 * <b>Key 不落库、不写日志、不进 warning</b>。
 *
 * <p>只对调用方指定的页（OCR 后仍低质量的页）调用，页数与采样由编排层控制；
 * 单页失败跳过，全部失败才把首个原因抛上去（编排层降级为已有结果 + warning）。
 *
 * <p>协议：openai（{@code /chat/completions} + image_url data URI）与 anthropic
 * （{@code /messages} + image block）都支持——模型管理里登记哪种就用哪种。
 */
@Component
public class ModelVlmClient implements CloudVlmClient {

    private static final Logger log = LoggerFactory.getLogger(ModelVlmClient.class);

    /** 约束模型输出为可直接切片的结构，不要解释性前后缀 */
    private static final String PROMPT = """
            你是文档解析助手。请把这一页 PDF 的内容转成结构化 Markdown：
            - 标题用 # / ## / ###；
            - 表格用 GFM 管道表格（不要用图片或 HTML）；
            - 列表保持原有层级；
            - 只输出 Markdown 正文，不要任何解释、不要代码围栏包裹整页。
            """;

    private final ModelGatewayService modelGatewayService;
    private final PdfParseProperties properties;
    private final ObjectMapper objectMapper;

    public ModelVlmClient(ModelGatewayService modelGatewayService,
                          PdfParseProperties properties,
                          ObjectMapper objectMapper) {
        this.modelGatewayService = modelGatewayService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean available() {
        return properties.getVlm().isEnabled();
    }

    @Override
    public List<VlmPage> describe(byte[] pdfBytes, List<Integer> pages, Long modelConfigId) {
        if (pages == null || pages.isEmpty()) {
            return List.of();
        }
        ModelCredentialsVO credentials = modelGatewayService.credentials(modelConfigId);
        if (credentials == null) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "视觉模型不可用（配置不存在或已停用）");
        }
        if (credentials.modelType() != null && !"vision".equals(credentials.modelType())) {
            // 防绕过：知识库选错类型的模型时直接拒绝，不要把 chat 模型当视觉模型调
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "所选模型不是视觉理解类型：" + credentials.modelType());
        }

        RestClient client = restClient();
        List<VlmPage> result = new ArrayList<>();
        Exception firstError = null;
        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            PDFRenderer renderer = new PDFRenderer(document);
            int total = document.getNumberOfPages();
            for (int page : pages) {
                if (page < 1 || page > total) {
                    continue;
                }
                try {
                    byte[] png = renderPng(renderer, page);
                    String text = describePage(client, credentials, png);
                    if (text != null && !text.isBlank()) {
                        result.add(new VlmPage(page, text));
                    }
                } catch (Exception e) {
                    log.warn("[knowledge] 视觉模型第 {} 页失败：{}", page, e.getMessage());
                    if (firstError == null) {
                        firstError = e;
                    }
                }
            }
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "视觉模型渲染 PDF 失败：" + e.getMessage());
        }
        if (result.isEmpty() && firstError != null) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "视觉模型调用失败：" + firstError.getMessage());
        }
        return result;
    }

    private String describePage(RestClient client, ModelCredentialsVO credentials, byte[] png)
            throws IOException {
        boolean anthropic = "anthropic".equalsIgnoreCase(credentials.protocol());
        String baseUrl = credentials.baseUrl();
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "视觉模型缺少 baseUrl");
        }
        String url = trimTrailingSlash(baseUrl) + (anthropic ? "/messages" : "/chat/completions");

        Map<String, Object> body = anthropic
                ? anthropicBody(credentials, png)
                : openAiBody(credentials, png);

        JsonNode root;
        try {
            var spec = client.post()
                    .uri(url)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON);
            if (anthropic) {
                spec = spec.header("x-api-key", credentials.apiKey())
                        .header("anthropic-version", "2023-06-01");
            } else {
                spec = spec.header("Authorization", "Bearer " + credentials.apiKey());
            }
            root = spec.body(body).retrieve().body(JsonNode.class);
        } catch (RuntimeException e) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "视觉模型请求失败：" + e.getMessage());
        }
        if (root == null) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "视觉模型返回为空");
        }
        if (anthropic) {
            JsonNode content = root.path("content");
            return content.isArray() && !content.isEmpty()
                    ? content.get(0).path("text").asText("") : "";
        }
        return root.path("choices").path(0).path("message").path("content").asText("");
    }

    private Map<String, Object> openAiBody(ModelCredentialsVO credentials, byte[] png) {
        String dataUri = "data:image/png;base64," + Base64.getEncoder().encodeToString(png);
        Map<String, Object> image = Map.of("type", "image_url",
                "image_url", Map.of("url", dataUri));
        Map<String, Object> text = Map.of("type", "text", "text", PROMPT);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", credentials.modelName());
        body.put("max_tokens", properties.getVlm().getMaxTokens());
        body.put("messages", List.of(Map.of("role", "user", "content", List.of(text, image))));
        return body;
    }

    private Map<String, Object> anthropicBody(ModelCredentialsVO credentials, byte[] png) {
        Map<String, Object> source = Map.of("type", "base64", "media_type", "image/png",
                "data", Base64.getEncoder().encodeToString(png));
        Map<String, Object> image = Map.of("type", "image", "source", source);
        Map<String, Object> text = Map.of("type", "text", "text", PROMPT);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", credentials.modelName());
        body.put("max_tokens", properties.getVlm().getMaxTokens());
        body.put("messages", List.of(Map.of("role", "user", "content", List.of(image, text))));
        return body;
    }

    private byte[] renderPng(PDFRenderer renderer, int page) throws IOException {
        BufferedImage image = renderer.renderImageWithDPI(
                page - 1, properties.getVlm().getDpi(), ImageType.RGB);
        int maxSide = properties.getVlm().getMaxImageSide();
        if (maxSide > 0 && Math.max(image.getWidth(), image.getHeight()) > maxSide) {
            // 200 DPI 的 A4 整页 base64 可能 1~3MB，部分厂商会 413/400；先等比缩小
            image = scaleToMaxSide(image, maxSide);
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        }
    }

    private static BufferedImage scaleToMaxSide(BufferedImage source, int maxSide) {
        double ratio = (double) maxSide / Math.max(source.getWidth(), source.getHeight());
        int width = Math.max(1, (int) Math.round(source.getWidth() * ratio));
        int height = Math.max(1, (int) Math.round(source.getHeight() * ratio));
        BufferedImage scaled = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = scaled.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return scaled;
    }

    private RestClient restClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(properties.getVlm().getConnectTimeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(properties.getVlm().getReadTimeoutMs()));
        return RestClient.builder().requestFactory(factory).build();
    }

    private static String trimTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    /** 仅用于测试：不构造真实 HTTP 调用的可用性判断 */
    static boolean protocolSupported(String protocol) {
        return protocol == null || "openai".equalsIgnoreCase(protocol)
                || "anthropic".equalsIgnoreCase(protocol);
    }
}