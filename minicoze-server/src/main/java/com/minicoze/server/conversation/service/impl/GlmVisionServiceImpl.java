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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.common.http.ChatEndpoints;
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

    /** 视觉描述的 token 上限。Anthropic 下 max_tokens 必填，实测 800 足够转写整屏报错信息 */
    private static final int VISION_MAX_TOKENS = 800;

    /** 描述提示词。要求客观描述，不预设用户意图 —— 具体问题由主模型接着问 */
    private static final String DESCRIBE_PROMPT =
            "请客观、完整地描述这张图片的内容。若图片包含文字（截图、表格、报错信息等），"
                    + "请原样准确转写出来。只输出描述本身，不要任何前缀或解释。";

    private final String apiKey;
    private final String baseUrl;
    private final String model;
    /**
     * 接入协议。null 按 openai 处理。
     *
     * 视觉模型同样可能是 anthropic 协议的（Anthropic Messages 支持 image 块），
     * 所以端点、鉴权头、请求体结构三处都要按协议区分。
     */
    private final String protocol;
    private final long timeoutMs;
    private final RestClient restClient;

    /**
     * 生产用主构造器。
     *
     * 必须显式标 {@code @Autowired}：类里还有一个供测试注入 RestClient 的次级构造器，
     * 两个构造器共存时 Spring 无法自行判断用哪个，会退回寻找无参构造器并报
     * "No default constructor found"，整个上下文起不来。
     */
    @Autowired
    public GlmVisionServiceImpl(
            @Value("${minicoze.vision.api-key:}") String apiKey,
            @Value("${minicoze.vision.base-url:https://open.bigmodel.cn/api/paas/v4}") String baseUrl,
            @Value("${minicoze.vision.model:glm-4.6v-flashx}") String model,
            @Value("${minicoze.vision.protocol:openai}") String protocol,
            @Value("${minicoze.vision.timeout-ms:15000}") long timeoutMs) {
        this.apiKey = apiKey;
        this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        this.model = model;
        this.protocol = protocol;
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

    /**
     * 供单元测试注入 RestClient 的构造器（包可见）。
     *
     * 为什么不改成构造器注入 RestClient：生产装配需要按配置建带超时的客户端，
     * 做成 @Bean 会让「超时随配置变」这件事散到配置类里，反而不直观。
     * 用一个只给测试用的次级构造器，生产路径与原来完全一致。
     */
    GlmVisionServiceImpl(String apiKey, String baseUrl, String model,
                         String protocol, RestClient restClient) {
        this.apiKey = apiKey;
        this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        this.model = model;
        this.protocol = protocol;
        this.timeoutMs = 15000L;
        this.restClient = restClient;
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

            // 端点与鉴权按协议分流：anthropic 走 /v1/messages + x-api-key
            String uri = ChatEndpoints.chatUri(baseUrl, protocol);
            RestClient.RequestBodySpec spec = restClient.post()
                    .uri(URI.create(uri))
                    .header(ChatEndpoints.apiKeyHeaderName(protocol),
                            ChatEndpoints.apiKeyHeaderValue(apiKey, protocol))
                    .contentType(MediaType.APPLICATION_JSON);
            if (ChatEndpoints.isAnthropic(protocol)) {
                // anthropic-version 是必填头，缺了上游拒绝。起初漏了这一步，
                // 是协议分支测试抓出来的 —— 只看「有没有返回描述」发现不了。
                spec = spec.header("anthropic-version", ChatEndpoints.ANTHROPIC_VERSION);
            }
            JsonNode root = spec
                    .body(buildBody(dataUrl, Base64.getEncoder().encodeToString(imageBytes), mimeType))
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

    /**
     * 组装请求体。
     *
     * 两套协议的图片块结构完全不同，这是视觉场景与文本场景最大的差异：
     * - OpenAI：{type:image_url, image_url:{url:"data:image/png;base64,..."}}
     * - Anthropic：{type:image, source:{type:base64, media_type, data}}
     *   Anthropic 的 media_type 与 data 是分开的两个字段，不能塞成一个 data URI。
     */
    private Map<String, Object> buildBody(String dataUrl, String base64Data, String mimeType) {
        Map<String, Object> imagePart;
        if (ChatEndpoints.isAnthropic(protocol)) {
            Map<String, Object> source = new LinkedHashMap<>();
            source.put("type", "base64");
            // media_type 必须是规范 MIME（image/jpeg 而非 image/jpg），由 normalizeMime 保证
            source.put("media_type", normalizeMime(mimeType));
            source.put("data", base64Data);

            imagePart = new LinkedHashMap<>();
            imagePart.put("type", "image");
            imagePart.put("source", source);
        } else {
            Map<String, Object> imageUrl = new LinkedHashMap<>();
            imageUrl.put("url", dataUrl);

            imagePart = new LinkedHashMap<>();
            imagePart.put("type", "image_url");
            imagePart.put("image_url", imageUrl);
        }

        Map<String, Object> textPart = new LinkedHashMap<>();
        textPart.put("type", "text");
        textPart.put("text", DESCRIBE_PROMPT);

        // 图片在前、提示在后：与智谱文档示例一致，实测识别正常；
        // Anthropic 也接受这个顺序
        List<Map<String, Object>> content = new ArrayList<>();
        content.add(imagePart);
        content.add(textPart);

        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "user");
        message.put("content", content);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", List.of(message));
        if (ChatEndpoints.isAnthropic(protocol)) {
            // Anthropic 的 max_tokens 必填，且探测时显式关思维链：
            // 视觉描述是客观转写，思维链只增加成本与延迟
            body.put("max_tokens", VISION_MAX_TOKENS);
            body.put("thinking", Map.of("type", "disabled"));
        }
        return body;
    }

    /**
     * 取响应正文；结构不符返回 null 交由调用方降级。
     *
     * - OpenAI：choices[0].message.content 是字符串
     * - Anthropic：content 是块数组，要挑 type=="text" 的块。
     *   直接取 content[0] 会拿到 thinking 块（若上游默认开思维链），
     *   表现为「描述里全是模型的内心独白」。
     */
    private String extractText(JsonNode root) {
        if (root == null) {
            return null;
        }
        if (ChatEndpoints.isAnthropic(protocol)) {
            JsonNode blocks = root.path("content");
            if (!blocks.isArray() || blocks.isEmpty()) {
                return null;
            }
            StringBuilder text = new StringBuilder();
            for (JsonNode block : blocks) {
                if ("text".equals(block.path("type").asText())) {
                    JsonNode value = block.path("text");
                    if (value.isTextual()) {
                        text.append(value.asText());
                    }
                }
            }
            return text.length() == 0 ? null : text.toString();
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
