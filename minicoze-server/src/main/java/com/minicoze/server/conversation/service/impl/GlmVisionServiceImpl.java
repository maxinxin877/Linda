package com.minicoze.server.conversation.service.impl;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.conversation.service.VisionService;

import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * 视觉理解：直连智谱 GLM-4.6V-FlashX 把图片转成文字描述。
 *
 * 选型依据（2026-11-15 实测）：免费的 GLM-4.6V-Flash 在高峰期持续返回
 * 1305「访问量过大」，连续 4 次全部失败；同一时间免费文本模型也如此。
 * 用户白天传图正好撞高峰，生产环境不能依赖免费档，故用 FlashX
 * （输入 0.15 元/M，实测一张 400x200 图片仅 117 prompt tokens，单张约 0.0001 元）。
 *
 * 🔴 失败一律返回 null，绝不抛异常：
 * 视觉理解是增强能力，它挂了应该是「模型看不到图」，而不是「整轮对话失败」。
 * 与 ContextCompressionService 同一口径。
 */
@Service
public class GlmVisionServiceImpl implements VisionService {

    private static final Logger log = LoggerFactory.getLogger(GlmVisionServiceImpl.class);

    /** 图片字节上限。base64 后体积膨胀约 33%，太大既慢又容易被上游拒绝 */
    private static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;

    /** 描述提示词。要求客观描述，不预设用户意图 —— 具体问题由主模型接着问 */
    private static final String DESCRIBE_PROMPT =
            "请客观、完整地描述这张图片的内容。若图片包含文字（截图、表格、报错信息等），"
                    + "请原样准确转写出来。只输出描述本身，不要任何前缀或解释。";

    private final String apiKey;
    private final String baseUrl;
    private final String model;
    private final long timeoutMs;
    private final RestClient restClient;

    public GlmVisionServiceImpl(
            @Value("${minicoze.vision.api-key:}") String apiKey,
            @Value("${minicoze.vision.base-url:https://open.bigmodel.cn/api/paas/v4}") String baseUrl,
            @Value("${minicoze.vision.model:glm-4.6v-flashx}") String model,
            @Value("${minicoze.vision.timeout-ms:15000}") long timeoutMs) {
        this.apiKey = apiKey;
        this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        this.model = model;
        this.timeoutMs = timeoutMs;

        /*
          用 JdkClientHttpRequestFactory 显式设超时。
          默认的 RestClient 没有读超时，视觉模型卡住时会把对话线程一直挂在那里 ——
          表现为「用户发完消息页面一直转圈」，比报错更难排查。
        */
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofMillis(timeoutMs));
        this.restClient = RestClient.builder().requestFactory(factory).build();

        if (this.apiKey == null || this.apiKey.isBlank()) {
            log.warn("[vision] 未配置 minicoze.vision.api-key，图片理解能力不可用（上传图片不会被理解）");
        } else {
            log.info("[vision] 已启用 model={} baseUrl={} timeout={}ms", this.model, this.baseUrl, timeoutMs);
        }
    }

    @Override
    public boolean available() {
        return apiKey != null && !apiKey.isBlank() && !baseUrl.isBlank();
    }

    @Override
    public String describe(byte[] imageBytes, String mimeType, String traceId) {
        if (!available()) {
            return null;
        }
        if (imageBytes == null || imageBytes.length == 0) {
            return null;
        }
        if (imageBytes.length > MAX_IMAGE_BYTES) {
            // 不抛：记录后返回 null，让调用方把「图片过大」写进用户可见的说明
            log.warn("[vision] 图片超过 {} 字节上限，跳过理解 traceId={} size={}",
                    MAX_IMAGE_BYTES, traceId, imageBytes.length);
            return null;
        }

        long started = System.currentTimeMillis();
        try {
            String dataUrl = "data:" + normalizeMime(mimeType) + ";base64,"
                    + Base64.getEncoder().encodeToString(imageBytes);

            JsonNode root = restClient.post()
                    .uri(URI.create(baseUrl + "/chat/completions"))
                    .header("Authorization", "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(buildBody(dataUrl))
                    .retrieve()
                    .body(JsonNode.class);

            String text = extractText(root);
            if (text == null || text.isBlank()) {
                log.warn("[vision] 上游返回空描述 traceId={}", traceId);
                return null;
            }
            log.info("[vision] 图片理解完成 traceId={} 耗时={}ms 描述长度={}",
                    traceId, System.currentTimeMillis() - started, text.length());
            return text;
        } catch (Exception ex) {
            /*
              捕获所有异常而不是分类处理：
              视觉理解失败不影响主流程，分太细没有收益，反而容易漏掉某类异常
              导致整轮对话被拖垮。日志里给足信息用于排查即可。
            */
            log.warn("[vision] 图片理解失败 traceId={} 耗时={}ms reason={}",
                    traceId, System.currentTimeMillis() - started, ex.getMessage());
            return null;
        }
    }

    private Map<String, Object> buildBody(String dataUrl) {
        Map<String, Object> imageUrl = new LinkedHashMap<>();
        imageUrl.put("url", dataUrl);

        Map<String, Object> imagePart = new LinkedHashMap<>();
        imagePart.put("type", "image_url");
        imagePart.put("image_url", imageUrl);

        Map<String, Object> textPart = new LinkedHashMap<>();
        textPart.put("type", "text");
        textPart.put("text", DESCRIBE_PROMPT);

        // 图片在前、提示在后：与智谱文档示例一致，实测识别正常
        List<Map<String, Object>> content = new ArrayList<>();
        content.add(imagePart);
        content.add(textPart);

        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "user");
        message.put("content", content);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", List.of(message));
        return body;
    }

    /** 从 OpenAI 兼容响应里取正文；结构不符返回 null 交由调用方降级 */
    private String extractText(JsonNode root) {
        if (root == null) {
            return null;
        }
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            return null;
        }
        JsonNode content = choices.get(0).path("message").path("content");
        return content.isTextual() ? content.asText() : null;
    }

    /** 上游只认标准 MIME；拿不到就按 png 兜底，比传空串安全 */
    private String normalizeMime(String mimeType) {
        if (mimeType == null || mimeType.isBlank()) {
            return "image/png";
        }
        String lower = mimeType.toLowerCase();
        return lower.startsWith("image/") ? lower : "image/png";
    }
}
